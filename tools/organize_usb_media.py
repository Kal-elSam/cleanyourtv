#!/usr/bin/env python3
"""Reorganize the root folder of a USB disk so a TV browses it fast. Nothing is ever deleted.

A TV file browser lists a folder's whole content before it shows anything, so a disk with
14,000 photos in its root is very slow. This tool moves them into <root>/<YYYY>/<MM>/ folders.

  python3 tools/organize_usb_media.py /Volumes/Papa                    # dry run (default)
  python3 tools/organize_usb_media.py /Volumes/Papa --apply            # really move the files
  python3 tools/organize_usb_media.py /Volumes/Papa --apply --convert-heic
  python3 tools/organize_usb_media.py /Volumes/Papa --apply --year 2018   # one batch: only 2018 media
  python3 tools/organize_usb_media.py /Volumes/Papa --apply --extras      # one batch: duplicates + .aae
  python3 tools/organize_usb_media.py /Volumes/Papa --apply --tv-copies   # small JPEG copies in TV/<YYYY>/
  python3 tools/organize_usb_media.py --undo plan.undo.csv             # move everything back

What it does, only for files directly in the root folder:
  * photos and videos go to <root>/YYYY/MM/ by their capture date: EXIF DateTimeOriginal for
    JPEG, the moov/mvhd (or QuickTime creationdate) of .mov/.mp4/.m4v, `mdls` (macOS) for the rest.
    Files whose only date is the modification time go to <root>/Sin fecha/ (counted in the report). An `mdls` date within 2 s
    of the file's birth time is untrusted (macOS fills it in for files with no metadata): mtime is
    used instead. Unreadable files are skipped and listed; zero-byte files are never duplicates.
  * a file whose full SHA-256 equals another file's is a duplicate: one copy stays in YYYY/MM
    (the name without a " 1" suffix is preferred) and the others go to <root>/_duplicates/.
    A name like "AADD8780 1.JPEG" is NOT a duplicate unless its bytes are identical.
  * .aae sidecar files go to <root>/_aae/.
  * files with no extension, or an extension this tool does not know, stay where they are and
    are listed in the report.
  * names starting with "." or "$" and existing subfolders are never touched.
  * a destination that exists is never overwritten: " (2)", " (3)"... is appended.

Batches: --year YYYY moves only the media captured that year (no duplicates, no .aae); --extras
moves only duplicates and .aae; --no-date moves only the files that have no trusted date. A root file identical to a file already in <root>/YYYY/MM/ is a
duplicate, so the final tree does not depend on the order of the batches. SHA-256 results are kept
in --hash-cache (keyed by path, size and mtime) so a later run does not re-read unchanged files.

Undo log: with --apply, the (dst,src) pairs of each batch of moves are appended to the --plan file
name with ".undo.csv" instead of ".csv" (plan.csv -> plan.undo.csv) before the batch is moved, so
batches that share one --plan share one undo log.
--undo moves the files back (never over a file that took their place), skips and reports malformed
rows, and removes only the folders the tool created (logged as "#created-dir" rows) once empty.
Duplicates are byte-compared with their kept copy right before they move. JPEGs made by --convert-heic are not removed by --undo.
"""
import argparse
import csv
import filecmp
import hashlib
import io
import json
import os
import plistlib
import re
import shutil
import struct
import subprocess
import sys
from collections import Counter, defaultdict
from datetime import datetime, timedelta, timezone

PHOTO_VIDEO_EXTENSIONS = {
    ".jpeg", ".jpg", ".heic", ".heif", ".png", ".gif", ".tif", ".tiff", ".webp", ".dng",
    ".mov", ".mp4", ".m4v", ".avi", ".3gp", ".mpg", ".mpeg", ".mts",
}
JPEG_EXTENSIONS = {".jpeg", ".jpg"}
VIDEO_EXTENSIONS = {".mov", ".mp4", ".m4v"}
SIDECAR_EXTENSION = ".aae"
NO_DATE_DIR = "Sin fecha"  # files whose only date is the untrusted mtime fallback
MAX_MOOV_BYTES = 64 << 20
MIN_VIDEO_YEAR = 2000
QT_EPOCH = datetime(1904, 1, 1, tzinfo=timezone.utc)
QT_CREATIONDATE_KEY = b"com.apple.quicktime.creationdate"
BATCH_SIZE = 500
BIRTH_TOLERANCE = 2  # seconds
CREATED_DIR = "#created-dir"  # undo log marker row: a folder the tool created
EXAMPLE_COUNT = 8
UNKNOWN_LISTED = 50
SUFFIX_RE = re.compile(r" \d+$")
YEAR_DIR_RE = re.compile(r"^\d{4}$")
MONTH_DIR_RE = re.compile(r"^\d{2}$")
DEFAULT_HASH_CACHE = "usb_media_hashes.json"
TV_DIR = "TV"
TV_MANIFEST = ".tv-manifest.jsonl"
TV_MAX_SIDE = 1920
TV_PHOTO_EXTENSIONS = {".jpg", ".jpeg", ".heic", ".heif", ".png"}


# --------------------------------------------------------------------------- dates

def _valid(text):
    try:
        value = datetime.strptime(text.strip("\0 "), "%Y:%m:%d %H:%M:%S")
    except ValueError:
        return None
    return value if value.year >= 1970 else None


def exif_date(path):
    """EXIF DateTimeOriginal (else DateTimeDigitized) of a JPEG as a naive datetime, or None."""
    try:
        with open(path, "rb") as f:
            if f.read(2) != b"\xff\xd8":
                return None
            while True:
                head = f.read(4)
                if len(head) < 4 or head[0] != 0xFF:
                    return None
                marker, length = head[1], struct.unpack(">H", head[2:4])[0]
                if marker in (0xDA, 0xD9):  # start of scan / end of image: no EXIF before it
                    return None
                if length < 2:  # corrupt segment: no usable EXIF
                    return None
                body = f.read(length - 2)
                if marker == 0xE1 and body.startswith(b"Exif\0\0"):
                    return _tiff_date(body[6:])
    except (OSError, ValueError, struct.error, IndexError, OverflowError):
        return None


def _tiff_date(tiff):
    if tiff[:2] == b"II":
        end = "<"
    elif tiff[:2] == b"MM":
        end = ">"
    else:
        return None

    def u16(off):
        return struct.unpack_from(end + "H", tiff, off)[0]

    def u32(off):
        return struct.unpack_from(end + "I", tiff, off)[0]

    def entries(ifd):
        for i in range(u16(ifd)):
            base = ifd + 2 + 12 * i
            tag, kind, count = u16(base), u16(base + 2), u32(base + 4)
            yield tag, kind, count, base + 8

    try:
        exif_ifd = None
        for tag, _kind, _count, value_at in entries(u32(4)):
            if tag == 0x8769:
                exif_ifd = u32(value_at)
        if exif_ifd is None:
            return None
        found = {}
        for tag, kind, count, value_at in entries(exif_ifd):
            if tag in (0x9003, 0x9004) and kind == 2 and count >= 19:
                start = u32(value_at) if count > 4 else value_at
                found[tag] = tiff[start:start + count].decode("ascii", "replace")
        for tag in (0x9003, 0x9004):
            if tag in found and _valid(found[tag]):
                return _valid(found[tag])
    except (struct.error, ValueError, IndexError, OverflowError):
        return None
    return None


def mdls_date(path):
    """kMDItemContentCreationDate from macOS `mdls` as a naive local datetime, or None.

    Uses `-plist -`, not `-raw`: -raw prints a localized date ("6:57:51 p.m."), the plist an ISO one.
    """
    if not shutil.which("mdls"):
        return None
    try:
        out = subprocess.run(
            ["mdls", "-plist", "-", "-name", "kMDItemContentCreationDate", path],
            capture_output=True, timeout=30,
        ).stdout
        value = plistlib.loads(out).get("kMDItemContentCreationDate")
    except (OSError, subprocess.SubprocessError, ValueError, plistlib.InvalidFileException):
        return None
    if not isinstance(value, datetime):
        return None
    if value.tzinfo:  # plistlib returns UTC as naive; treat aware values the same way
        value = value.astimezone().replace(tzinfo=None)
    else:
        value = value.replace(tzinfo=timezone.utc).astimezone().replace(tzinfo=None)
    return value if value.year >= 1970 else None


def _boxes(f, start, end):
    """Yield (type, payload_start, payload_end) for the boxes of f between start and end.

    Handles 64-bit largesize (size == 1) and size == 0 (to the end); stops at a malformed box."""
    pos = start
    while pos + 8 <= end:
        f.seek(pos)
        head = f.read(8)
        if len(head) < 8:
            return
        size, kind = struct.unpack(">I4s", head)
        header = 8
        if size == 1:
            big = f.read(8)
            if len(big) < 8:
                return
            size, header = struct.unpack(">Q", big)[0], 16
        elif size == 0:
            size = end - pos
        if size < header or pos + size > end:
            return
        yield kind, pos + header, pos + size
        pos += size


def _quicktime_creationdate(moov, start, end):
    """The com.apple.quicktime.creationdate value (a local naive datetime) in moov/meta, or None."""
    for kind, a, b in _boxes(moov, start, end):
        if kind != b"meta":
            continue
        moov.seek(a + 4)
        # ISO files have 4 version/flags bytes before the children, old QuickTime files do not
        first = moov.read(4)
        keys, items = [], []
        for ckind, ca, cb in _boxes(moov, a if first in (b"hdlr", b"keys", b"ilst") else a + 4, b):
            moov.seek(ca)
            if ckind == b"keys":
                count = struct.unpack(">I", moov.read(8)[4:8])[0]
                for _kind, ka, kb in _boxes(moov, ca + 8, cb):
                    moov.seek(ka)
                    keys.append(moov.read(kb - ka))
                    if len(keys) >= count:
                        break
            elif ckind == b"ilst":
                for ikind, ia, ib in _boxes(moov, ca, cb):
                    for dkind, da, db in _boxes(moov, ia, ib):
                        if dkind == b"data":
                            moov.seek(da + 8)
                            items.append((struct.unpack(">I", ikind)[0], moov.read(db - da - 8)))
        for index, value in items:
            if 1 <= index <= len(keys) and keys[index - 1] == QT_CREATIONDATE_KEY:
                return _parse_iso_local(value.decode("ascii", "replace").strip("\0 "))
    return None


def _parse_iso_local(text):
    text = re.sub(r"([+-]\d\d)(\d\d)$", r"\1:\2", text.replace("Z", "+00:00"))
    value = datetime.fromisoformat(text)
    return value.astimezone().replace(tzinfo=None) if value.tzinfo else value


def _plausible(value):
    return value if value and MIN_VIDEO_YEAR <= value.year and value <= datetime.now() else None


def video_date(path):
    """Capture date of an ISO-BMFF/QuickTime video (naive local datetime) or None.

    Prefers moov/meta com.apple.quicktime.creationdate, else moov/mvhd creation_time (UTC seconds
    since 1904). 0, pre-2000 and future values count as missing; any parse error returns None."""
    try:
        with open(path, "rb") as f:
            end = os.fstat(f.fileno()).st_size
            for kind, a, b in _boxes(f, 0, end):  # mdat and the rest are skipped by seeking
                if kind != b"moov":
                    continue
                if b - a > MAX_MOOV_BYTES:
                    return None
                f.seek(a)
                moov = io.BytesIO(f.read(b - a))
                size = b - a
                try:
                    qt = _plausible(_quicktime_creationdate(moov, 0, size))
                except (ValueError, struct.error, OverflowError, OSError):
                    qt = None
                if qt:
                    return qt
                for ckind, ca, _cb in _boxes(moov, 0, size):
                    if ckind != b"mvhd":
                        continue
                    moov.seek(ca)
                    version = moov.read(4)[0]
                    seconds = struct.unpack(">Q", moov.read(12)[:8])[0] if version == 1 \
                        else struct.unpack(">I", moov.read(4))[0]
                    if not seconds:
                        return None
                    utc = QT_EPOCH + timedelta(seconds=seconds)
                    return _plausible(utc.astimezone().replace(tzinfo=None))
                return None
    except (OSError, ValueError, struct.error, OverflowError, IndexError):
        return None
    return None


def capture_date(path, ext):
    """(datetime, source) with source one of exif, video, mdls, mtime."""
    if ext in JPEG_EXTENSIONS:
        value = exif_date(path)
        if value:
            return value, "exif"
    if ext in VIDEO_EXTENSIONS:
        value = video_date(path)
        if value:
            return value, "video"
    st = os.stat(path)
    value = mdls_date(path)
    if value:
        birth = getattr(st, "st_birthtime", None)
        # mdls falls back to the filesystem birth time for files with no embedded date: untrusted
        if birth is None or abs((value - datetime.fromtimestamp(birth)).total_seconds()) > BIRTH_TOLERANCE:
            return value, "mdls"
    return datetime.fromtimestamp(st.st_mtime), "mtime"


def _sips_write(src, dst, options, resize=None):
    """Run `sips` to write a JPEG of src at dst: to a *.partial.jpeg first, then renamed; never over
    an existing dst. True on success; a failure leaves no partial file."""
    tmp = os.path.splitext(dst)[0] + ".partial.jpeg"
    try:
        cmd = ["sips", "-s", "format", "jpeg", "-s", "formatOptions", options]
        if resize:
            cmd += ["-Z", str(resize)]
        result = subprocess.run(cmd + [src, "--out", tmp], capture_output=True, text=True, timeout=300)
        if result.returncode == 0 and os.path.exists(tmp) and not os.path.lexists(dst):
            os.rename(tmp, dst)
            return True
    except (OSError, subprocess.SubprocessError):
        pass
    try:
        os.remove(tmp)
    except OSError:
        pass
    return False


def sips_convert(src, dst):
    """Write a JPEG (quality 90) of a HEIC with macOS `sips`; True on success."""
    return _sips_write(src, dst, "90")


def image_size(path):
    """(width, height) from `sips -g`, or None."""
    try:
        out = subprocess.run(["sips", "-g", "pixelWidth", "-g", "pixelHeight", path],
                             capture_output=True, text=True, timeout=60)
        if out.returncode != 0:
            return None
        width = re.search(r"pixelWidth:\s*(\d+)", out.stdout)
        height = re.search(r"pixelHeight:\s*(\d+)", out.stdout)
        return (int(width.group(1)), int(height.group(1))) if width and height else None
    except (OSError, subprocess.SubprocessError):
        return None


def sips_tv_copy(src, dst):
    """Write a TV-sized JPEG (quality 85, longest side at most 1920) of src; True on success.

    `sips -Z` upscales smaller images (a 100x50 image became 1920x960), so -Z is passed only when
    a side is over 1920; an image whose size cannot be read is not converted."""
    size = image_size(src)
    if not size:
        return False
    return _sips_write(src, dst, "85", TV_MAX_SIDE if max(size) > TV_MAX_SIDE else None)


# --------------------------------------------------------------------------- planning

def file_hash(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def keeper_key(name):
    stem = os.path.splitext(name)[0]
    return (bool(SUFFIX_RE.search(stem)), name.casefold(), name)


class Namer:
    """Hands out destinations that exist neither on disk nor in the plan."""

    def __init__(self):
        self.taken = set()

    def free(self, directory, name):
        stem, ext = os.path.splitext(name)
        candidate, n = name, 1
        while True:
            path = os.path.join(directory, candidate)
            key = path.casefold()
            if key not in self.taken and not os.path.lexists(path):
                self.taken.add(key)
                return path
            n += 1
            candidate = "%s (%d)%s" % (stem, n, ext)


class HashCache:
    """SHA-256 results keyed by relative path; an entry is reused only if size and mtime_ns match."""

    def __init__(self, path=None):
        self.path = path
        self.entries = {}
        if path and os.path.exists(path):
            try:
                with open(path) as f:
                    loaded = json.load(f)
                if isinstance(loaded, dict):
                    self.entries = loaded
            except (OSError, ValueError):
                self.entries = {}

    def digest(self, root, path, st):
        rel = os.path.relpath(path, root)
        hit = self.entries.get(rel)
        if (isinstance(hit, list) and len(hit) >= 3 and hit[0] == st.st_size
                and hit[1] == st.st_mtime_ns and isinstance(hit[2], str)):
            return hit[2]
        value = file_hash(path)
        self.entries[rel] = [st.st_size, st.st_mtime_ns, value]
        return value

    def rekey(self, old_rel, new_rel):
        hit = self.entries.pop(old_rel, None)
        if hit:
            self.entries[new_rel] = hit

    def save(self):
        if not self.path:
            return
        tmp = self.path + ".tmp"
        with open(tmp, "w") as f:
            json.dump(self.entries, f)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, self.path)


def organized_media(root):
    """Media files already inside <root>/YYYY/MM/ (4-digit year, 2-digit month) or <root>/Sin fecha/."""
    found = []

    def collect(directory):
        with os.scandir(directory) as it:
            for entry in sorted(it, key=lambda e: e.name):
                if (not entry.name.startswith((".", "$")) and entry.is_file(follow_symlinks=False)
                        and os.path.splitext(entry.name)[1].lower() in PHOTO_VIDEO_EXTENSIONS):
                    found.append((entry.path, entry.stat()))

    for year in sorted(os.listdir(root)):
        year_dir = os.path.join(root, year)
        if os.path.islink(year_dir) or not os.path.isdir(year_dir):
            continue
        if year == NO_DATE_DIR:
            collect(year_dir)
            continue
        if not YEAR_DIR_RE.match(year):
            continue
        for month in sorted(os.listdir(year_dir)):
            month_dir = os.path.join(year_dir, month)
            if not MONTH_DIR_RE.match(month) or os.path.islink(month_dir) or not os.path.isdir(month_dir):
                continue
            collect(month_dir)
    return found


def build_plan(root, year=None, extras=False, cache=None, no_date=False):
    """Scan the root folder. Returns a dict with the moves and everything the report needs.

    year: only media captured that year move; extras: only duplicates and .aae move;
    no_date: only media with no trusted capture date move (to <root>/Sin fecha).
    """
    cache = cache or HashCache()
    plan = {"moves": [], "unknown": [], "hidden": 0, "scanned": 0, "dup_bytes": 0,
            "dup_count": 0, "aae": 0, "sources": Counter(), "years": Counter(), "heic": [],
            "unreadable": [], "zero": [], "nodate": 0}
    stats = {}
    media, aae = [], []
    with os.scandir(root) as it:
        entries = sorted(it, key=lambda e: e.name)
    for entry in entries:
        if entry.name.startswith((".", "$")):
            plan["hidden"] += 1
            continue
        if not entry.is_file(follow_symlinks=False):
            continue
        plan["scanned"] += 1
        ext = os.path.splitext(entry.name)[1].lower()
        if ext == SIDECAR_EXTENSION:
            aae.append(entry)
        elif ext in PHOTO_VIDEO_EXTENSIONS:
            try:
                stats[entry.path] = entry.stat()
            except OSError:
                plan["unreadable"].append(entry.name)
                continue
            media.append((entry, ext))
        else:
            plan["unknown"].append(entry.name)

    by_size = defaultdict(list)
    for entry, ext in media:
        by_size[stats[entry.path].st_size].append((entry, ext))
    organized_by_size = defaultdict(list)
    if by_size:
        for path, st in organized_media(root):
            organized_by_size[st.st_size].append((path, st))
    duplicates, keepers = [], []  # duplicates: (entry, name of the copy that stays)
    for size, group in by_size.items():
        if size == 0:  # empty files are never duplicates of each other
            plan["zero"].extend(entry.name for entry, _ext in group)
            keepers.extend(group)
            continue
        twins = organized_by_size.get(size, [])
        if len(group) == 1 and not twins:
            keepers.extend(group)
            continue
        by_hash = defaultdict(lambda: {"root": [], "organized": []})
        for entry, ext in group:
            try:
                digest = cache.digest(root, entry.path, stats[entry.path])
            except OSError:
                plan["unreadable"].append(entry.name)
                continue
            by_hash[digest]["root"].append((entry, ext))
        for path, st in twins:
            try:
                digest = cache.digest(root, path, st)
            except OSError:
                continue
            by_hash[digest]["organized"].append(path)
        for same in by_hash.values():
            mine = sorted(same["root"], key=lambda pair: keeper_key(pair[0].name))
            if not mine:
                continue
            if same["organized"]:  # a copy is already in YYYY/MM: every root copy is a duplicate
                stays, extra = os.path.relpath(sorted(same["organized"])[0], root), mine
            else:
                stays, extra = mine[0][0].name, mine[1:]
                keepers.append(mine[0])
            for entry, _ext in extra:
                duplicates.append((entry, stays))

    if not year and not no_date:
        for entry, stays in duplicates:
            plan["moves"].append((entry.path, ("_duplicates", entry.name), "duplicate-of:" + stays))
            plan["dup_count"] += 1
            plan["dup_bytes"] += stats[entry.path].st_size
        for entry in aae:
            plan["moves"].append((entry.path, ("_aae", entry.name), "aae"))
            plan["aae"] += 1
    if not extras:
        for entry, ext in keepers:
            try:
                when, source = capture_date(entry.path, ext)
            except OSError:
                plan["unreadable"].append(entry.name)
                continue
            untrusted = source == "mtime"
            if (year and (untrusted or when.year != year)) or (no_date and not untrusted):
                continue
            plan["sources"][source] += 1
            if untrusted:
                plan["nodate"] += 1
                folder = (NO_DATE_DIR,)
            else:
                plan["years"]["%04d" % when.year] += 1
                folder = ("%04d" % when.year, "%02d" % when.month)
            plan["moves"].append((entry.path, folder + (entry.name,), "date:" + source))
            if ext in (".heic", ".heif"):
                plan["heic"].append(entry.name)

    namer = Namer()
    final = []
    for src, parts, reason in sorted(plan["moves"], key=lambda m: m[0]):
        dst = namer.free(os.path.join(root, *parts[:-1]), parts[-1])
        final.append((src, dst, reason))
    plan["moves"] = final
    return plan


def write_plan_csv(path, moves):
    with open(path, "w", newline="") as f:
        writer = csv.writer(f)
        writer.writerow(["src", "dst", "reason"])
        writer.writerows(moves)


def print_report(plan, apply, convert_heic, plan_path):
    print("%s: %d files scanned in the root folder" % ("APPLY" if apply else "DRY RUN", plan["scanned"]))
    print("To move: %d" % len(plan["moves"]))
    for year in sorted(plan["years"]):
        print("  %s: %d" % (year, plan["years"][year]))
    print("Duplicates: %d (%d bytes) -> _duplicates" % (plan["dup_count"], plan["dup_bytes"]))
    print(".aae sidecars: %d -> _aae" % plan["aae"])
    sources = plan["sources"]
    print("Date sources: exif=%d video=%d mdls=%d mtime=%d"
          % (sources["exif"], sources["video"], sources["mdls"], sources["mtime"]))
    print("No capture date: %d -> %s" % (plan["nodate"], NO_DATE_DIR))
    print("Skipped (unreadable): %d" % len(plan["unreadable"]))
    for name in plan["unreadable"][:UNKNOWN_LISTED]:
        print("  unreadable, left in place: %s" % name)
    print("Zero-byte files: %d (never treated as duplicates)" % len(plan["zero"]))
    for name in plan["zero"][:UNKNOWN_LISTED]:
        print("  zero-byte: %s" % name)
    print("Skipped: %d (unknown extension: %d, hidden/system: %d)"
          % (len(plan["unknown"]) + plan["hidden"], len(plan["unknown"]), plan["hidden"]))
    for name in plan["unknown"][:UNKNOWN_LISTED]:
        print("  left in place: %s" % name)
    if len(plan["unknown"]) > UNKNOWN_LISTED:
        print("  ... and %d more" % (len(plan["unknown"]) - UNKNOWN_LISTED))
    if convert_heic:
        print("HEIC to convert: %d" % len(plan["heic"]))
    for src, dst, reason in plan["moves"][:EXAMPLE_COUNT]:
        print("  e.g. %s -> %s  [%s]" % (os.path.basename(src), os.path.relpath(dst, os.path.dirname(src)), reason))
    print("Plan written to %s" % plan_path)
    if not apply:
        print("Dry run: nothing was changed. Add --apply to move the files.")


# --------------------------------------------------------------------------- TV copies

def read_tv_manifest(root):
    """{source relative path: copy relative path} from <root>/TV/.tv-manifest.jsonl (bad lines skipped)."""
    done = {}
    try:
        with open(os.path.join(root, TV_DIR, TV_MANIFEST), encoding="utf-8") as f:
            for line in f:
                try:
                    row = json.loads(line)
                    done[row["src"]] = row["copy"]
                except (ValueError, KeyError, TypeError):
                    continue
    except OSError:
        pass
    return done


def tv_copy_name(path, parts, ext):
    """File name of the TV copy: 'YYYY-MM-DD HH.MM.SS stem.jpg', else 'YYYY-MM stem.jpg' (YYYY/MM
    source) or 'stem.jpg' (Sin fecha) when the capture date is not trusted."""
    stem = os.path.splitext(os.path.basename(path))[0]
    when, source = capture_date(path, ext)
    if source != "mtime":
        return when.strftime("%Y-%m-%d %H.%M.%S ") + stem + ".jpg"
    if len(parts) == 2:
        return "%s-%s %s.jpg" % (parts[0], parts[1], stem)
    return stem + ".jpg"


def build_tv_plan(root):
    """Photos in <root>/YYYY/MM and <root>/Sin fecha that still need a copy under <root>/TV."""
    plan = {"copies": [], "done": 0, "years": Counter(), "unreadable": []}
    manifest = read_tv_manifest(root)
    namer = Namer()
    for path, _st in organized_media(root):
        ext = os.path.splitext(path)[1].lower()
        if ext not in TV_PHOTO_EXTENSIONS:
            continue
        rel = os.path.relpath(path, root)
        parts = rel.split(os.sep)
        folder = NO_DATE_DIR if len(parts) == 2 else parts[0]
        if rel in manifest and os.path.lexists(os.path.join(root, manifest[rel])):
            plan["done"] += 1
            continue
        try:
            name = tv_copy_name(path, parts[:-1], ext)
        except OSError:
            plan["unreadable"].append(rel)
            continue
        dst = namer.free(os.path.join(root, TV_DIR, folder), name)
        plan["copies"].append((path, dst, "tv-copy"))
        plan["years"][folder] += 1
    return plan


def apply_tv_copies(root, copies):
    """Create the copies; each success is appended to the manifest at once. Returns (created, failed)."""
    created, failed = 0, []
    manifest = os.path.join(root, TV_DIR, TV_MANIFEST)
    for src, dst, _reason in copies:
        try:
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            ok = sips_tv_copy(src, dst)
        except OSError:
            ok = False
        if not ok:
            failed.append(src)
            continue
        with open(manifest, "a", encoding="utf-8") as f:
            f.write(json.dumps({"src": os.path.relpath(src, root), "copy": os.path.relpath(dst, root)}) + "\n")
            f.flush()
            os.fsync(f.fileno())
        created += 1
    return created, failed


def run_tv_copies(root, plan_path, apply):
    plan = build_tv_plan(root)
    write_plan_csv(plan_path, plan["copies"])
    print("%s: TV copies of the photos in YYYY/MM and Sin fecha" % ("APPLY" if apply else "DRY RUN"))
    print("To create: %d" % len(plan["copies"]))
    for folder in sorted(plan["years"]):
        print("  %s: %d" % (folder, plan["years"][folder]))
    print("Already done: %d" % plan["done"])
    print("Skipped (unreadable): %d" % len(plan["unreadable"]))
    for rel in plan["unreadable"][:UNKNOWN_LISTED]:
        print("  unreadable: %s" % rel)
    print("Plan written to %s" % plan_path)
    if not apply:
        print("Dry run: nothing was changed. Add --apply to create the copies.")
        return 0
    created, failed = apply_tv_copies(root, plan["copies"])
    print("Created %d copies in %s; manifest: %s" % (created, os.path.join(root, TV_DIR), TV_MANIFEST))
    print("Failed: %d" % len(failed))
    for src in failed[:UNKNOWN_LISTED]:
        print("  not converted: %s" % src)
    return 1 if failed and not created else 0


# --------------------------------------------------------------------------- apply / undo

def undo_log_path(plan_path):
    base, ext = os.path.splitext(plan_path)
    return base + ".undo" + (ext or ".csv")


def _new_dirs(batch, logged):
    """Folders the batch's destinations need that do not exist yet (and are not logged yet)."""
    found = []
    for _src, dst, _reason in batch:
        directory = os.path.dirname(dst)
        while directory and directory not in logged and not os.path.exists(directory):
            logged.add(directory)
            found.append(directory)
            directory = os.path.dirname(directory)
    return found


def _identical_to_keeper(root, src, reason, dst_of):
    """True unless a duplicate differs byte for byte from the copy that stays (or that copy is gone)."""
    keeper = os.path.join(root, reason[len("duplicate-of:"):])
    if not os.path.lexists(keeper):
        keeper = dst_of.get(keeper, keeper)  # the keeper may already have moved in this run
    try:
        return filecmp.cmp(src, keeper, shallow=False)
    except OSError:
        return False


def apply_moves(moves, log_path, root):
    """Move in batches, appending each batch's (dst,src) rows to the undo log first (flushed and
    fsynced before any rename of that batch). Folders the batch creates are logged as marker rows.
    Duplicates are byte-compared with their keeper just before they move. Returns failures."""
    failures = []
    dst_of = {src: dst for src, dst, _reason in moves}
    logged = set()
    fresh = not os.path.exists(log_path) or os.path.getsize(log_path) == 0
    torn = False
    if not fresh:
        with open(log_path, "rb") as existing:
            existing.seek(-1, os.SEEK_END)
            torn = existing.read(1) != b"\n"
    with open(log_path, "a", newline="") as log:
        writer = csv.writer(log)
        if torn:
            log.write("\n")
        if fresh:
            writer.writerow(["dst", "src"])
            log.flush()
            os.fsync(log.fileno())
        for start in range(0, len(moves), BATCH_SIZE):
            batch = moves[start:start + BATCH_SIZE]
            writer.writerows((CREATED_DIR, directory) for directory in _new_dirs(batch, logged))
            writer.writerows((dst, src) for src, dst, _reason in batch)
            log.flush()
            os.fsync(log.fileno())
            for src, dst, reason in batch:
                try:
                    if reason.startswith("duplicate-of:") and not _identical_to_keeper(root, src, reason, dst_of):
                        failures.append((src, "duplicate check failed: not identical to the copy that stays"))
                        continue
                    if os.path.lexists(dst):
                        raise FileExistsError(dst)
                    os.makedirs(os.path.dirname(dst), exist_ok=True)
                    os.rename(src, dst)
                except OSError as error:
                    failures.append((src, str(error)))
    return failures


def convert_heics(moves):
    """Convert the HEICs that were dated and organized (never the ones moved to _duplicates)."""
    converted, skipped, failed = 0, 0, 0
    for _src, dst, reason in moves:
        if (not reason.startswith("date:") or os.path.splitext(dst)[1].lower() not in (".heic", ".heif")
                or not os.path.exists(dst)):
            continue
        target = os.path.splitext(dst)[0] + ".jpeg"
        if os.path.lexists(target):
            skipped += 1
        elif sips_convert(dst, target):
            converted += 1
        else:
            failed += 1
    return converted, skipped, failed


def undo(log_path):
    with open(log_path, newline="") as f:
        rows = [row for row in csv.reader(f) if row and row != ["dst", "src"]]
    restored, problems, created = 0, [], set()
    moved = []
    for row in rows:
        if len(row) != 2:
            problems.append("malformed row skipped: %s" % ",".join(row))
        elif row[0] == CREATED_DIR:
            created.add(row[1])
        else:
            moved.append(row)
    for dst, src in reversed(moved):
        if not os.path.lexists(dst):
            if not os.path.lexists(src):
                problems.append("%s: not found, not restored (neither %s nor the original exists)" % (src, dst))
            continue  # else logged but never moved, or already restored
        if os.path.lexists(src):
            problems.append("%s: original name is taken, left at %s" % (src, dst))
            continue
        try:
            os.rename(dst, src)
        except OSError as error:
            problems.append("%s: %s" % (dst, error))
            continue
        restored += 1
    for directory in sorted(created, key=len, reverse=True):
        try:
            os.rmdir(directory)  # only the folders the tool created, and only when empty
        except OSError:
            pass
    print("Restored %d files from %s" % (restored, log_path))
    for line in problems:
        print("NOT restored: " + line)
    return 1 if problems else 0


# --------------------------------------------------------------------------- command line

def _year(text):
    if not re.fullmatch(r"\d{4}", text):
        raise argparse.ArgumentTypeError("expected a 4-digit year, got %r" % text)
    return int(text)


def main(argv=None):
    parser = argparse.ArgumentParser(
        prog="organize_usb_media.py",
        description="Move the photos and videos in a disk's root folder into YYYY/MM folders. "
                    "Dry run unless --apply is given. Nothing is ever deleted.")
    parser.add_argument("root", nargs="?", help="the volume's root folder, e.g. /Volumes/Papa")
    parser.add_argument("--apply", action="store_true",
                        help="really move the files (default: only report and write the plan)")
    parser.add_argument("--plan", metavar="FILE", default="usb_media_plan.csv",
                        help="where to write the plan CSV (src,dst,reason); default ./usb_media_plan.csv. "
                             "Must not be inside the root. With --apply the undo log is written "
                             "next to it as <name>.undo.csv")
    parser.add_argument("--convert-heic", action="store_true",
                        help="after organizing, make a .jpeg (quality 90, macOS sips) next to each .heic "
                             "moved in this run; the HEIC is kept; skipped if the .jpeg exists")
    parser.add_argument("--hash-cache", metavar="FILE", default=DEFAULT_HASH_CACHE,
                        help="JSON file caching SHA-256 by (path, size, mtime); default "
                             "./usb_media_hashes.json. Must not be inside the root")
    batch = parser.add_mutually_exclusive_group()
    batch.add_argument("--year", metavar="YYYY", type=_year,
                       help="only move media captured in this year (no duplicates, no .aae)")
    batch.add_argument("--no-date", action="store_true",
                       help="only move media with no trusted capture date (to 'Sin fecha')")
    batch.add_argument("--extras", action="store_true",
                       help="only move duplicates (to _duplicates) and .aae (to _aae)")
    batch.add_argument("--tv-copies", action="store_true",
                       help="build <root>/TV/<YYYY>/ (and TV/Sin fecha/) with small JPEG copies (quality 85, "
                            "longest side 1920 px, never upscaled; macOS sips) of the photos already in "
                            "YYYY/MM and Sin fecha, named 'YYYY-MM-DD HH.MM.SS name.jpg' so they sort by date. "
                            "Originals are never touched; a second run adds only what is missing "
                            "(TV/.tv-manifest.jsonl). Exit 1 only if every conversion failed")
    parser.add_argument("--undo", metavar="LOG.csv",
                        help="move back every file listed in an undo log (dst,src) and exit")
    args = parser.parse_args(argv)

    if args.undo:
        if args.root or args.apply or args.convert_heic or args.year or args.extras or args.no_date or args.tv_copies:
            parser.error("--undo takes only the log file")
        return undo(args.undo)
    if not args.root:
        parser.error("the root folder is required (or use --undo)")
    root = os.path.abspath(args.root)
    if not os.path.isdir(root):
        print("Not a folder: %s" % root, file=sys.stderr)
        return 2
    plan_path = os.path.abspath(args.plan)
    log_path = undo_log_path(plan_path)
    cache_path = os.path.abspath(args.hash_cache)
    if plan_path.endswith(".undo.csv"):
        print("--plan must not end with .undo.csv (that name is the undo log's): %s" % plan_path, file=sys.stderr)
        return 2

    def resolved(path):  # symlinks followed, case folded (macOS volumes ignore case)
        return os.path.realpath(path).casefold()

    real_root = resolved(root)
    for path in (plan_path, log_path, cache_path):
        if os.path.commonpath([real_root, resolved(path)]) == real_root:
            print("The plan, undo log and hash cache must not be written inside the disk: %s" % path, file=sys.stderr)
            return 2
    if len({resolved(plan_path), resolved(log_path), resolved(cache_path)}) < 3:
        print("The plan, undo log and hash cache must be three different files", file=sys.stderr)
        return 2

    if args.tv_copies:
        if args.convert_heic:
            parser.error("--tv-copies cannot be combined with --convert-heic")
        return run_tv_copies(root, plan_path, args.apply)
    cache = HashCache(cache_path)
    plan = build_plan(root, year=args.year, extras=args.extras, cache=cache,
                      no_date=args.no_date)
    cache.save()
    write_plan_csv(plan_path, plan["moves"])
    print_report(plan, args.apply, args.convert_heic, plan_path)
    if not plan["moves"]:
        print("Nothing to move.")
        return 0
    if not args.apply:
        return 0
    failures = apply_moves(plan["moves"], log_path, root)
    failed = {src for src, _error in failures}
    for src, dst, _reason in plan["moves"]:
        if src not in failed:
            cache.rekey(os.path.relpath(src, root), os.path.relpath(dst, root))
    cache.save()
    print("Moved %d files; undo log: %s" % (len(plan["moves"]) - len(failures), log_path))
    for src, error in failures:
        print("NOT moved: %s (%s)" % (src, error))
    code = 1 if failures else 0
    if args.convert_heic:
        done, skipped, failed = convert_heics(plan["moves"])
        print("HEIC converted: %d, skipped (jpeg exists): %d, failed: %d" % (done, skipped, failed))
        code = code or (1 if failed else 0)
    return code


if __name__ == "__main__":
    sys.exit(main())
