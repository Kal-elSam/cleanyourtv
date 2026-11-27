"""tools/organize_usb_media.py reorganizes a USB disk's root folder without deleting anything.

Every test builds a fake volume in a temporary directory; mdls and sips are mocked, so neither
is needed. The S# in each docstring is the requirement in seguimiento/usb-media-organizer.md.

Run from the repository root: python3 -m unittest tests.test_organize_usb_media -v
"""
import contextlib
import hashlib
import importlib.util
import io
import os
from pathlib import Path
import struct
import tempfile
import time
import unittest
from datetime import datetime, timezone
from unittest import mock


ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "tools" / "organize_usb_media.py"


def load_module():
    spec = importlib.util.spec_from_file_location("organize_usb_media", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def make_jpeg(date_text, extra=b""):
    """A tiny JPEG whose only metadata is an EXIF DateTimeOriginal ("YYYY:MM:DD HH:MM:SS")."""
    value = date_text.encode("ascii") + b"\0"
    ifd0 = struct.pack(">H", 1) + struct.pack(">HHII", 0x8769, 4, 1, 26) + struct.pack(">I", 0)
    exif = struct.pack(">H", 1) + struct.pack(">HHII", 0x9003, 2, len(value), 44) + struct.pack(">I", 0)
    tiff = b"MM\0*" + struct.pack(">I", 8) + ifd0 + exif + value
    payload = b"Exif\0\0" + tiff
    return b"\xff\xd8\xff\xe1" + struct.pack(">H", len(payload) + 2) + payload + b"\xff\xd9" + extra


QT_EPOCH_OFFSET = 2082844800  # seconds from 1904-01-01 to 1970-01-01


def box(kind, payload=b"", large=False):
    if large:
        return struct.pack(">I4sQ", 1, kind, 16 + len(payload)) + payload
    return struct.pack(">I4s", 8 + len(payload), kind) + payload


def mvhd(unix_seconds, version=0):
    seconds = unix_seconds + QT_EPOCH_OFFSET if unix_seconds else 0
    if version == 1:
        return box(b"mvhd", struct.pack(">B3xQQ", 1, seconds, seconds) + b"\0" * 80)
    return box(b"mvhd", struct.pack(">B3xII", 0, seconds, seconds) + b"\0" * 80)


def qt_meta(date_text):
    keys = box(b"keys", struct.pack(">II", 0, 1) + box(b"mdta", b"com.apple.quicktime.creationdate"))
    data = box(b"data", struct.pack(">II", 1, 0) + date_text.encode("ascii"))
    ilst = box(b"ilst", box(struct.pack(">I", 1), data))
    return box(b"meta", box(b"hdlr", b"\0" * 24) + keys + ilst)


def make_video(unix_seconds, version=0, large_mdat=False, extra_moov=b"", mdat_size=64):
    mdat = box(b"mdat", b"\1" * mdat_size, large=large_mdat)
    return box(b"ftyp", b"qt  \0\0\0\0qt  ") + mdat + box(b"moov", mvhd(unix_seconds, version) + extra_moov)


def utc_ts(text):
    return int(datetime.strptime(text, "%Y-%m-%d %H:%M:%S").replace(tzinfo=timezone.utc).timestamp())


def local_naive(text):
    value = datetime.strptime(text, "%Y-%m-%d %H:%M:%S").replace(tzinfo=timezone.utc)
    return value.astimezone().replace(tzinfo=None)


def write(path, data=b"x", mtime=None):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    if mtime is not None:
        os.utime(path, (mtime, mtime))
    return path


def ts(text):
    return time.mktime(datetime.strptime(text, "%Y-%m-%d %H:%M:%S").timetuple())


def snapshot(root):
    """Every path under root with its kind and content hash: the tree "exactly"."""
    result = {}
    for dirpath, dirnames, filenames in os.walk(root):
        for name in dirnames:
            result[os.path.relpath(os.path.join(dirpath, name), root)] = ("dir", None)
        for name in filenames:
            full = os.path.join(dirpath, name)
            result[os.path.relpath(full, root)] = ("file", hashlib.sha256(Path(full).read_bytes()).hexdigest())
    return result


class OrganizeTestCase(unittest.TestCase):
    def setUp(self):
        self.mod = load_module()
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.work = Path(tmp.name)
        self.root = self.work / "vol"
        self.root.mkdir()
        self.plan = self.work / "out" / "plan.csv"
        self.plan.parent.mkdir()
        self.cache = self.plan.with_name("hashes.json")
        self.mdls = mock.patch.object(self.mod, "mdls_date", return_value=None)
        self.sips = mock.patch.object(self.mod, "sips_convert", return_value=True)
        self.mdls_mock = self.mdls.start()
        self.sips_mock = self.sips.start()
        self.addCleanup(self.mdls.stop)
        self.addCleanup(self.sips.stop)

    def run_tool(self, *args, with_root=True):
        argv = ([str(self.root)] if with_root else []) + list(args)
        if "--plan" not in args and "--undo" not in args:
            argv += ["--plan", str(self.plan)]
        if "--hash-cache" not in args and "--undo" not in args:
            argv += ["--hash-cache", str(self.cache)]
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            code = self.mod.main(argv)
        return code, out.getvalue()

    @property
    def undo_log(self):
        return self.plan.with_name("plan.undo.csv")


class TestDryRun(OrganizeTestCase):
    def test_dry_run_changes_nothing_and_writes_plan_outside(self):
        """S5: without --apply nothing on disk changes; the plan CSV goes where --plan says."""
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        write(self.root / "A 1.JPEG", make_jpeg("2024:09:14 10:00:00"))
        write(self.root / "x.aae", b"aae")
        write(self.root / "NOEXT", b"video")
        write(self.root / "Trips" / "t.jpg", make_jpeg("2020:01:01 00:00:00"))
        before = snapshot(self.root)
        code, out = self.run_tool()
        self.assertEqual(code, 0, out)
        self.assertEqual(snapshot(self.root), before)
        self.assertFalse(self.undo_log.exists())
        rows = self.plan.read_text().splitlines()
        self.assertEqual(rows[0], "src,dst,reason")
        self.assertEqual(len(rows), 4)
        self.assertIn("2024", out)
        self.assertIn("exif", out)

    def test_report_counts_duplicates_aae_unknown_and_date_sources(self):
        """S5/S7: the summary lists duplicate count and bytes, aae count, date sources, unknown names."""
        data = make_jpeg("2024:09:14 10:00:00")
        write(self.root / "A.JPEG", data)
        write(self.root / "A 1.JPEG", data)
        write(self.root / "x.aae", b"aae")
        write(self.root / "BACJ1906", b"video")
        write(self.root / "old.png", b"png", mtime=ts("2019-03-05 12:00:00"))
        _, out = self.run_tool()
        self.assertIn("Duplicates: 1 (%d bytes)" % len(data), out)
        self.assertIn(".aae sidecars: 1", out)
        self.assertIn("exif=1", out)
        self.assertIn("mtime=1", out)
        self.assertIn("BACJ1906", out)
        self.assertIn("No capture date: 1 -> Sin fecha", out)

    def test_mtime_fallback_goes_to_sin_fecha_and_is_counted(self):
        """S1/S14: untrusted (mtime) dates go to Sin fecha, not YYYY/MM, and are counted."""
        write(self.root / "old.png", b"png", mtime=ts("2019-03-05 12:00:00"))
        _, out = self.run_tool("--apply")
        self.assertTrue((self.root / "Sin fecha" / "old.png").exists())
        self.assertFalse((self.root / "2019").exists())
        self.assertIn("No capture date: 1 -> Sin fecha", out)

    def test_plan_inside_the_volume_is_refused(self):
        """S5: the default plan must not land on the disk; an explicit one inside the root is refused."""
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        code, out = self.run_tool("--plan", str(self.root / "plan.csv"))
        self.assertEqual(code, 2)
        self.assertFalse((self.root / "plan.csv").exists())


class TestApply(OrganizeTestCase):
    def test_apply_moves_into_year_month_by_exif(self):
        """S1: JPEG goes to <root>/YYYY/MM/ by EXIF DateTimeOriginal, not by mtime."""
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"), mtime=ts("2001-01-01 00:00:00"))
        code, out = self.run_tool("--apply")
        self.assertEqual(code, 0, out)
        self.assertTrue((self.root / "2024" / "09" / "A.JPEG").exists())
        self.assertFalse((self.root / "A.JPEG").exists())

    def test_heic_uses_mdls_date(self):
        """S1: non-JPEG files take their date from mdls when it answers."""
        write(self.root / "H.HEIC", b"heic", mtime=ts("2001-01-01 00:00:00"))
        self.mdls_mock.return_value = datetime(2022, 12, 25, 8, 0, 0)
        _, out = self.run_tool("--apply")
        self.assertTrue((self.root / "2022" / "12" / "H.HEIC").exists())
        self.assertIn("mdls=1", out)

    def test_identical_suffixed_copy_goes_to_duplicates(self):
        """S2: a " 1" file byte-identical to its twin is moved to _duplicates, the plain name is kept."""
        data = make_jpeg("2024:09:14 10:00:00")
        write(self.root / "AADD.JPEG", data)
        write(self.root / "AADD 1.JPEG", data)
        self.run_tool("--apply")
        self.assertTrue((self.root / "2024" / "09" / "AADD.JPEG").exists())
        self.assertTrue((self.root / "_duplicates" / "AADD 1.JPEG").exists())
        self.assertFalse((self.root / "2024" / "09" / "AADD 1.JPEG").exists())

    def test_non_identical_suffixed_copy_is_organized_not_duplicate(self):
        """S2: same name pattern but different bytes is not a duplicate."""
        write(self.root / "AADD.JPEG", make_jpeg("2024:09:14 10:00:00"))
        write(self.root / "AADD 1.JPEG", make_jpeg("2024:09:14 10:00:00", extra=b"different"))
        self.run_tool("--apply")
        self.assertTrue((self.root / "2024" / "09" / "AADD.JPEG").exists())
        self.assertTrue((self.root / "2024" / "09" / "AADD 1.JPEG").exists())
        self.assertFalse((self.root / "_duplicates").exists())

    def test_duplicate_keeper_prefers_name_without_suffix_whatever_the_order(self):
        """S2: the keeper is the name without " 1" even when only the suffixed name sorts first."""
        data = make_jpeg("2024:09:14 10:00:00")
        write(self.root / "B 1.JPEG", data)
        write(self.root / "B.JPEG", data)
        write(self.root / "B 2.JPEG", data)
        self.run_tool("--apply")
        self.assertTrue((self.root / "2024" / "09" / "B.JPEG").exists())
        self.assertEqual(sorted(os.listdir(self.root / "_duplicates")), ["B 1.JPEG", "B 2.JPEG"])

    def test_duplicate_name_collision_gets_counter(self):
        """S2/S6: two duplicates with the same name never overwrite each other in _duplicates."""
        data = make_jpeg("2024:09:14 10:00:00")
        write(self.root / "C.JPEG", data)
        write(self.root / "_duplicates" / "C.JPEG", b"already here")
        write(self.root / "C 1.JPEG", data)
        self.run_tool("--apply")
        self.assertEqual((self.root / "_duplicates" / "C.JPEG").read_bytes(), b"already here")
        self.assertTrue((self.root / "_duplicates" / "C 1.JPEG").exists())

    def test_aae_goes_to_aae_folder(self):
        """S3: .aae sidecars are moved to <root>/_aae/."""
        write(self.root / "IMG_1.AAE", b"aae")
        write(self.root / "IMG_2.aae", b"aae2")
        self.run_tool("--apply")
        self.assertEqual(sorted(os.listdir(self.root / "_aae")), ["IMG_1.AAE", "IMG_2.aae"])

    def test_hidden_system_entries_and_existing_subfolders_untouched(self):
        """S6: names starting with . or $, and everything inside existing subfolders, stay put."""
        write(self.root / ".hidden.jpeg", make_jpeg("2020:01:01 00:00:00"))
        write(self.root / "$secret.jpeg", make_jpeg("2020:01:01 00:00:00"))
        write(self.root / ".Spotlight-V100" / "s.jpeg", b"s")
        write(self.root / "$RECYCLE.BIN" / "r.jpeg", b"r")
        write(self.root / "Trips" / "t.jpg", make_jpeg("2020:01:01 00:00:00"))
        write(self.root / "Trips" / "t.aae", b"aae")
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        before = snapshot(self.root)
        self.run_tool("--apply")
        after = snapshot(self.root)
        for name in before:
            if name != "A.JPEG":
                self.assertEqual(after[name], before[name], name)
        self.assertNotIn("A.JPEG", after)

    def test_name_collision_never_overwrites(self):
        """S6: an existing destination is kept; the newcomer gets " (2)", then " (3)"."""
        write(self.root / "2024" / "09" / "A.JPEG", b"original in folder")
        write(self.root / "2024" / "09" / "A (2).JPEG", b"second in folder")
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        self.run_tool("--apply")
        self.assertEqual((self.root / "2024" / "09" / "A.JPEG").read_bytes(), b"original in folder")
        self.assertEqual((self.root / "2024" / "09" / "A (2).JPEG").read_bytes(), b"second in folder")
        self.assertTrue((self.root / "2024" / "09" / "A (3).JPEG").exists())

    def test_no_extension_file_stays_and_is_reported(self):
        """S7: files without a (known) extension are left in place and listed, never guessed."""
        write(self.root / "BACJ1906", b"video bytes")
        write(self.root / "notes.txt", b"text")
        _, out = self.run_tool("--apply")
        self.assertTrue((self.root / "BACJ1906").exists())
        self.assertTrue((self.root / "notes.txt").exists())
        self.assertIn("BACJ1906", out)
        self.assertIn("notes.txt", out)

    def test_second_apply_is_a_noop(self):
        """S6: running again after apply finds nothing to move and changes nothing."""
        data = make_jpeg("2024:09:14 10:00:00")
        write(self.root / "A.JPEG", data)
        write(self.root / "A 1.JPEG", data)
        write(self.root / "x.aae", b"aae")
        write(self.root / "NOEXT", b"v")
        self.run_tool("--apply")
        after_first = snapshot(self.root)
        code, out = self.run_tool("--apply")
        self.assertEqual(code, 0, out)
        self.assertEqual(snapshot(self.root), after_first)
        self.assertIn("Nothing to move", out)

    def test_undo_log_is_written_before_the_moves(self):
        """S6: the (dst,src) undo log already holds a batch's rows when its first rename runs."""
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        seen = []
        real_rename = os.rename

        def spy(src, dst):
            seen.append(self.undo_log.read_text() if self.undo_log.exists() else "")
            return real_rename(src, dst)

        with mock.patch.object(self.mod.os, "rename", side_effect=spy):
            self.run_tool("--apply")
        self.assertTrue(seen)
        self.assertTrue(seen[0].startswith("dst,src"))
        self.assertIn("A.JPEG", seen[0])


class TestUndo(OrganizeTestCase):
    def test_undo_restores_the_original_tree_exactly(self):
        """S6: --undo <log> moves every file back and removes the folders the tool created."""
        data = make_jpeg("2024:09:14 10:00:00")
        write(self.root / "A.JPEG", data)
        write(self.root / "A 1.JPEG", data)
        write(self.root / "B.JPEG", make_jpeg("2021:02:03 04:05:06"))
        write(self.root / "x.aae", b"aae")
        write(self.root / "NOEXT", b"v")
        write(self.root / "Trips" / "t.jpg", b"t")
        write(self.root / ".hidden", b"h")
        before = snapshot(self.root)
        self.run_tool("--apply")
        self.assertNotEqual(snapshot(self.root), before)
        code, out = self.run_tool("--undo", str(self.undo_log), with_root=False)
        self.assertEqual(code, 0, out)
        self.assertEqual(snapshot(self.root), before)

    def test_undo_does_not_overwrite_a_file_that_took_the_original_name(self):
        """S6: if the original name is taken again, that file is kept and the move is reported."""
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        self.run_tool("--apply")
        write(self.root / "A.JPEG", b"new file")
        code, out = self.run_tool("--undo", str(self.undo_log), with_root=False)
        self.assertEqual((self.root / "A.JPEG").read_bytes(), b"new file")
        self.assertTrue((self.root / "2024" / "09" / "A.JPEG").exists())
        self.assertNotEqual(code, 0)


class BatchTestCase(OrganizeTestCase):
    def populate(self):
        d18, d19 = make_jpeg("2018:05:06 07:08:09"), make_jpeg("2019:01:02 03:04:05")
        write(self.root / "A.JPEG", d18)
        write(self.root / "A 1.JPEG", d18)
        write(self.root / "B.JPEG", d19)
        write(self.root / "C.JPEG", make_jpeg("2018:06:07 08:09:10"))
        write(self.root / "x.aae", b"aae")
        write(self.root / "Trips" / "t.jpg", b"t")


class TestBatches(BatchTestCase):
    def test_year_moves_only_that_year(self):
        """S8: --year moves only media of that year; other years, duplicates and .aae stay in root."""
        self.populate()
        code, out = self.run_tool("--apply", "--year", "2018")
        self.assertEqual(code, 0, out)
        self.assertTrue((self.root / "2018" / "05" / "A.JPEG").exists())
        self.assertTrue((self.root / "2018" / "06" / "C.JPEG").exists())
        for name in ("A 1.JPEG", "B.JPEG", "x.aae"):
            self.assertTrue((self.root / name).exists(), name)
        self.assertFalse((self.root / "_duplicates").exists())
        self.assertFalse((self.root / "_aae").exists())
        self.assertFalse((self.root / "2019").exists())

    def test_year_dry_run_changes_nothing(self):
        """S8: --year also works as a dry run: the plan lists only that year."""
        self.populate()
        before = snapshot(self.root)
        code, out = self.run_tool("--year", "2019")
        self.assertEqual(code, 0, out)
        self.assertEqual(snapshot(self.root), before)
        self.assertEqual(len(self.plan.read_text().splitlines()), 2)

    def test_extras_moves_only_duplicates_and_aae(self):
        """S9: --extras moves duplicates and .aae only; media stays in root."""
        self.populate()
        self.run_tool("--apply", "--extras")
        self.assertTrue((self.root / "_duplicates" / "A 1.JPEG").exists())
        self.assertTrue((self.root / "_aae" / "x.aae").exists())
        for name in ("A.JPEG", "B.JPEG", "C.JPEG"):
            self.assertTrue((self.root / name).exists(), name)
        self.assertEqual([p.name for p in self.root.iterdir() if p.name[:1].isdigit()], [])

    def test_without_flags_behaviour_is_unchanged(self):
        """S9: no --year/--extras moves everything, as before."""
        self.populate()
        self.run_tool("--apply")
        self.assertTrue((self.root / "2018" / "05" / "A.JPEG").exists())
        self.assertTrue((self.root / "2019" / "01" / "B.JPEG").exists())
        self.assertTrue((self.root / "_duplicates" / "A 1.JPEG").exists())
        self.assertTrue((self.root / "_aae" / "x.aae").exists())

    def test_year_and_extras_are_mutually_exclusive(self):
        """S9: --year with --extras is an argparse error (exit 2)."""
        self.populate()
        with self.assertRaises(SystemExit) as caught:
            self.run_tool("--year", "2018", "--extras")
        self.assertEqual(caught.exception.code, 2)

    def test_batch_order_does_not_change_the_result(self):
        """S10: years-then-extras and extras-then-years give the same tree and _duplicates set."""
        results = []
        for order in (("--year 2018", "--year 2019", "--extras"), ("--extras", "--year 2018", "--year 2019")):
            self.setUp()
            self.populate()
            for step in order:
                code, out = self.run_tool("--apply", *step.split())
                self.assertEqual(code, 0, out)
            results.append((snapshot(self.root), sorted(os.listdir(self.root / "_duplicates"))))
        self.assertEqual(results[0], results[1])
        self.assertEqual(results[0][1], ["A 1.JPEG"])

    def test_root_file_identical_to_one_in_year_month_is_a_duplicate(self):
        """S10: a root file whose twin is already in YYYY/MM goes to _duplicates, even with no suffix."""
        data = make_jpeg("2018:05:06 07:08:09")
        write(self.root / "2018" / "05" / "Z.JPEG", data)
        write(self.root / "Y.JPEG", data)
        self.run_tool("--apply", "--extras")
        self.assertTrue((self.root / "_duplicates" / "Y.JPEG").exists())
        self.assertTrue((self.root / "2018" / "05" / "Z.JPEG").exists())

    def test_other_subfolders_are_not_searched_for_twins(self):
        """S10: only <root>/YYYY/MM counts; a twin in any other folder is ignored."""
        data = make_jpeg("2018:05:06 07:08:09")
        write(self.root / "Trips" / "Z.JPEG", data)
        write(self.root / "2018" / "extra" / "Z.JPEG", data)
        write(self.root / "Y.JPEG", data)
        self.run_tool("--apply")
        self.assertTrue((self.root / "2018" / "05" / "Y.JPEG").exists())
        self.assertFalse((self.root / "_duplicates").exists())


class TestHashCache(BatchTestCase):
    def counting(self):
        calls = []
        real = self.mod.file_hash

        def spy(path):
            calls.append(path)
            return real(path)

        return calls, mock.patch.object(self.mod, "file_hash", side_effect=spy)

    def test_second_run_does_not_rehash_unchanged_files(self):
        """S11: cached hashes are reused when size and mtime_ns match."""
        self.populate()
        calls, patch = self.counting()
        with patch:
            self.run_tool("--extras")
            first = len(calls)
            self.run_tool("--extras")
        self.assertGreater(first, 0)
        self.assertEqual(len(calls), first)
        self.assertTrue(self.cache.exists())

    def test_changed_mtime_forces_a_rehash(self):
        """S11: a different mtime_ns invalidates the cached entry."""
        self.populate()
        calls, patch = self.counting()
        with patch:
            self.run_tool("--extras")
            first = len(calls)
            os.utime(self.root / "A.JPEG", (1_000_000_000, 1_000_000_000))
            self.run_tool("--extras")
        self.assertEqual(len(calls) - first, 1)

    def test_entry_follows_the_file_after_a_move(self):
        """S11: after a move the entry is re-keyed to the new path, so no re-hash is needed there."""
        self.populate()
        self.run_tool("--apply", "--year", "2018")
        calls, patch = self.counting()
        with patch:
            self.run_tool("--extras")
        hashed = [os.path.relpath(c, self.root) for c in calls]
        self.assertNotIn(os.path.join("2018", "05", "A.JPEG"), hashed)

    def test_cache_inside_the_volume_is_refused(self):
        """S11: --hash-cache inside the root exits 2 and writes nothing there."""
        self.populate()
        code, _ = self.run_tool("--hash-cache", str(self.root / "h.json"))
        self.assertEqual(code, 2)
        self.assertFalse((self.root / "h.json").exists())

    def test_cache_is_written_atomically(self):
        """S11: the cache is saved through a temp file and os.replace, leaving no temp file."""
        self.populate()
        with mock.patch.object(self.mod.os, "replace", wraps=os.replace) as replace:
            self.run_tool("--extras")
        self.assertTrue(replace.called)
        self.assertEqual(sorted(p.name for p in self.plan.parent.iterdir() if p.name.endswith(".tmp")), [])


class TestAppendedUndo(BatchTestCase):
    def test_two_batches_share_one_undo_log_and_undo_restores_everything(self):
        """S12: batches with the same --plan append to one undo log; one --undo restores the tree."""
        self.populate()
        before = snapshot(self.root)
        self.run_tool("--apply", "--year", "2018")
        first_rows = self.undo_log.read_text().splitlines()
        self.run_tool("--apply", "--extras")
        rows = self.undo_log.read_text().splitlines()
        self.assertEqual(rows[:len(first_rows)], first_rows)
        self.assertGreater(len(rows), len(first_rows))
        self.assertEqual(rows.count("dst,src"), 1)
        code, out = self.run_tool("--undo", str(self.undo_log), with_root=False)
        self.assertEqual(code, 0, out)
        self.assertEqual(snapshot(self.root), before)

    def test_each_batch_is_fsynced_before_its_renames(self):
        """S12: the log is flushed and fsynced before the first rename of a batch."""
        self.populate()
        events = []
        real_fsync, real_rename = os.fsync, os.rename
        with mock.patch.object(self.mod.os, "fsync", side_effect=lambda fd: (events.append("fsync"), real_fsync(fd))[1]), \
                mock.patch.object(self.mod.os, "rename", side_effect=lambda a, b: (events.append("rename"), real_rename(a, b))[1]):
            self.run_tool("--apply")
        self.assertLess(events.index("fsync"), events.index("rename"))
        self.assertIn("A.JPEG", self.undo_log.read_text())


class TestConvertHeic(OrganizeTestCase):
    def test_dry_run_never_calls_sips(self):
        """S4/S5: --convert-heic without --apply converts nothing."""
        write(self.root / "H.HEIC", b"heic")
        _, out = self.run_tool("--convert-heic")
        self.sips_mock.assert_not_called()
        self.assertIn("HEIC to convert: 1", out)

    def test_convert_creates_jpeg_next_to_heic_and_keeps_original(self):
        """S4: after organizing, a .jpeg is requested next to each .heic; the HEIC stays."""
        write(self.root / "H.HEIC", b"heic")
        self.mdls_mock.return_value = datetime(2023, 5, 6, 7, 8, 9)
        self.run_tool("--apply", "--convert-heic")
        folder = self.root / "2023" / "05"
        self.sips_mock.assert_called_once_with(str(folder / "H.HEIC"), str(folder / "H.jpeg"))
        self.assertTrue((folder / "H.HEIC").exists())

    def test_convert_skips_when_jpeg_exists(self):
        """S4: an existing .jpeg beside the HEIC is never replaced."""
        write(self.root / "2023" / "05" / "H.jpeg", b"already")
        write(self.root / "H.HEIC", b"heic")
        self.mdls_mock.return_value = datetime(2023, 5, 6, 7, 8, 9)
        self.run_tool("--apply", "--convert-heic")
        self.sips_mock.assert_not_called()
        self.assertEqual((self.root / "2023" / "05" / "H.jpeg").read_bytes(), b"already")


class TestReviewFixes(OrganizeTestCase):
    """Second-review corrections (T5): B1-B3 and R1-R8."""

    def test_corrupt_jpeg_segment_does_not_abort_exif_parsing(self):
        """B1/S1: a JPEG segment of length 0 means no EXIF, not a crash."""
        with tempfile.TemporaryDirectory() as tmp:
            path = write(Path(tmp) / "c.jpg", b"\xff\xd8\xff\xe1\x00\x00" + b"junk" * 10)
            self.assertIsNone(self.mod.exif_date(str(path)))

    def test_apply_survives_a_corrupt_jpeg_next_to_good_files(self):
        """B1/S1: a corrupt JPEG never aborts the run; the good files are moved."""
        write(self.root / "bad.jpg", b"\xff\xd8\xff\xe1\x00\x00" + b"junk" * 10, mtime=ts("2020-02-02 02:02:02"))
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        write(self.root / "B.JPEG", make_jpeg("2021:02:03 04:05:06"))
        code, out = self.run_tool("--apply")
        self.assertEqual(code, 0, out)
        self.assertTrue((self.root / "2024" / "09" / "A.JPEG").exists())
        self.assertTrue((self.root / "2021" / "02" / "B.JPEG").exists())

    def test_unreadable_file_is_skipped_left_in_place_and_reported(self):
        """B1/S1: a file that cannot be dated or hashed stays in the root and is listed."""
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        write(self.root / "bad.png", b"png")
        real = self.mod.capture_date

        def flaky(path, ext):
            if path.endswith("bad.png"):
                raise OSError("I/O error")
            return real(path, ext)

        with mock.patch.object(self.mod, "capture_date", side_effect=flaky):
            code, out = self.run_tool("--apply")
        self.assertEqual(code, 0, out)
        self.assertTrue((self.root / "bad.png").exists())
        self.assertTrue((self.root / "2024" / "09" / "A.JPEG").exists())
        self.assertIn("Skipped (unreadable): 1", out)
        self.assertIn("bad.png", out)

    def test_unreadable_hash_candidate_is_skipped(self):
        """B1: a file whose hash cannot be read is left in place and reported."""
        write(self.root / "A.JPEG", b"same-size-1")
        write(self.root / "B.JPEG", b"same-size-2")
        real = self.mod.file_hash

        def flaky(path):
            if path.endswith("B.JPEG"):
                raise OSError("I/O error")
            return real(path)

        with mock.patch.object(self.mod, "file_hash", side_effect=flaky):
            code, out = self.run_tool("--apply")
        self.assertEqual(code, 0, out)
        self.assertTrue((self.root / "B.JPEG").exists())
        self.assertIn("Skipped (unreadable): 1", out)

    def test_heic_in_duplicates_is_not_converted_and_count_matches(self):
        """B2/S4: only date keepers are converted; the dry-run count equals what apply attempts."""
        write(self.root / "H.HEIC", b"heic", mtime=ts("2023-05-06 07:08:09"))
        write(self.root / "H 1.HEIC", b"heic", mtime=ts("2023-05-06 07:08:09"))
        _, dry = self.run_tool("--convert-heic")
        self.assertIn("HEIC to convert: 1", dry)
        self.run_tool("--apply", "--convert-heic")
        self.assertEqual(self.sips_mock.call_count, 1)
        self.assertTrue((self.root / "_duplicates" / "H 1.HEIC").exists())
        self.assertFalse((self.root / "_duplicates" / "H 1.jpeg").exists())

    def test_mdls_date_equal_to_birth_time_is_untrusted(self):
        """B3/S1: an mdls date within 2 s of the birth time is replaced by mtime and counted as untrusted."""
        path = write(self.root / "shot.png", b"png", mtime=ts("2019-03-05 12:00:00"))
        birth = getattr(os.stat(path), "st_birthtime", None)
        if birth is None:
            self.skipTest("no st_birthtime on this platform")
        self.mdls_mock.return_value = datetime.fromtimestamp(birth + 1)
        _, out = self.run_tool("--apply")
        self.assertTrue((self.root / "Sin fecha" / "shot.png").exists())
        self.assertIn("No capture date: 1 -> Sin fecha", out)
        self.assertIn("mdls=0", out)

    def test_mdls_date_far_from_birth_time_is_trusted(self):
        """B3/S1: a genuine mdls date (different from birth time) stays trusted."""
        write(self.root / "v.mov", b"mov", mtime=ts("2001-01-01 00:00:00"))
        self.mdls_mock.return_value = datetime(2018, 7, 8, 9, 10, 11)
        _, out = self.run_tool("--apply")
        self.assertTrue((self.root / "2018" / "07" / "v.mov").exists())
        self.assertIn("mdls=1", out)

    def test_undo_skips_malformed_rows_and_continues(self):
        """R1/S12: a torn row is reported, the other rows are still restored."""
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        self.run_tool("--apply")
        with open(self.undo_log, "a") as f:
            f.write("/only/one/field\n")
        code, out = self.run_tool("--undo", str(self.undo_log), with_root=False)
        self.assertTrue((self.root / "A.JPEG").exists())
        self.assertIn("malformed", out)
        self.assertNotEqual(code, 0)

    def test_apply_terminates_a_torn_log_line_before_appending(self):
        """R1/S12: a log whose last line lacks a newline gets one before the next batch."""
        self.undo_log.write_text("dst,src\n/x,/y")
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        self.run_tool("--apply")
        lines = self.undo_log.read_text().splitlines()
        self.assertIn("/x,/y", lines)

    def test_plan_undo_and_cache_must_be_distinct_files(self):
        """R2/S6: --plan p.undo.csv (or any shared path) is refused with exit 2 and nothing is overwritten."""
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        keep = self.work / "out" / "p.undo.csv"
        keep.write_text("dst,src\nprecious,row\n")
        code, _ = self.run_tool("--plan", str(keep))
        self.assertEqual(code, 2)
        self.assertEqual(keep.read_text(), "dst,src\nprecious,row\n")
        code, _ = self.run_tool("--plan", str(self.plan), "--hash-cache", str(self.plan))
        self.assertEqual(code, 2)

    def test_confinement_follows_symlinks_and_case_aliases(self):
        """R3/S5: realpath and case-insensitive comparison keep the outputs off the disk."""
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        link = self.work / "link"
        os.symlink(self.root, link)
        code, _ = self.run_tool("--plan", str(link / "plan.csv"))
        self.assertEqual(code, 2)
        self.assertFalse((self.root / "plan.csv").exists())
        code, _ = self.run_tool("--hash-cache", str(link / "h.json"))
        self.assertEqual(code, 2)
        code, _ = self.run_tool("--plan", str(self.root).upper() + "/plan.csv")
        self.assertEqual(code, 2)

    def test_poisoned_hash_cache_never_moves_a_non_identical_duplicate(self):
        """R4/S2: each duplicate is byte-compared with its keeper before it moves."""
        a, b = write(self.root / "A.JPEG", b"AAAA"), write(self.root / "A 1.JPEG", b"BBBB")
        entries = {n: [4, os.stat(p).st_mtime_ns, "h" * 64] for n, p in (("A.JPEG", a), ("A 1.JPEG", b))}
        self.cache.write_text(self.mod.json.dumps(entries))
        code, out = self.run_tool("--apply")
        self.assertTrue(b.exists())
        self.assertFalse((self.root / "_duplicates").exists())
        self.assertIn("duplicate check failed", out)
        self.assertNotEqual(code, 0)

    def test_failed_sips_leaves_no_partial_jpeg(self):
        """R5/S4: sips writes to a temp name; a failure removes it and no .jpeg appears."""
        mod = load_module()
        src, dst = self.work / "H.HEIC", self.work / "H.jpeg"
        src.write_bytes(b"heic")

        def fake(cmd, **_kw):
            Path(cmd[cmd.index("--out") + 1]).write_bytes(b"partial")
            return mock.Mock(returncode=1)

        with mock.patch.object(mod.subprocess, "run", side_effect=fake):
            self.assertFalse(mod.sips_convert(str(src), str(dst)))
        self.assertEqual(sorted(p.name for p in self.work.iterdir() if p.name.startswith("H")), ["H.HEIC"])

        def good(cmd, **_kw):
            Path(cmd[cmd.index("--out") + 1]).write_bytes(b"jpeg")
            return mock.Mock(returncode=0)

        with mock.patch.object(mod.subprocess, "run", side_effect=good):
            self.assertTrue(mod.sips_convert(str(src), str(dst)))
        self.assertEqual(dst.read_bytes(), b"jpeg")
        self.assertEqual(sorted(p.name for p in self.work.iterdir() if p.name.startswith("H")), ["H.HEIC", "H.jpeg"])

    def test_undo_reports_rows_lost_on_both_sides(self):
        """R6/S6: dst and src both missing is "not found, not restored" and a non-zero exit."""
        log = self.work / "out" / "lost.undo.csv"
        log.write_text("dst,src\n%s,%s\n" % (self.root / "2024" / "gone.jpg", self.root / "gone.jpg"))
        code, out = self.run_tool("--undo", str(log), with_root=False)
        self.assertIn("not found, not restored", out)
        self.assertNotEqual(code, 0)

    def test_undo_keeps_folders_that_existed_before(self):
        """R6/S6: only folders the tool created are removed; pre-existing ones and the root stay."""
        (self.root / "2024" / "09").mkdir(parents=True)
        write(self.root / "A.JPEG", make_jpeg("2024:09:14 10:00:00"))
        write(self.root / "B.JPEG", make_jpeg("2021:02:03 04:05:06"))
        self.run_tool("--apply")
        code, out = self.run_tool("--undo", str(self.undo_log), with_root=False)
        self.assertEqual(code, 0, out)
        self.assertTrue((self.root / "2024" / "09").is_dir())
        self.assertFalse((self.root / "2021").exists())
        self.assertTrue(self.root.is_dir())

    def test_zero_byte_files_are_not_duplicates_and_are_listed(self):
        """R7/S2: empty files are organized by date, never paired as duplicates, and reported."""
        write(self.root / "Z.JPEG", b"", mtime=ts("2020-01-02 03:04:05"))
        write(self.root / "Z 1.JPEG", b"", mtime=ts("2020-01-02 03:04:05"))
        _, out = self.run_tool("--apply")
        self.assertTrue((self.root / "Sin fecha" / "Z.JPEG").exists())
        self.assertTrue((self.root / "Sin fecha" / "Z 1.JPEG").exists())
        self.assertFalse((self.root / "_duplicates").exists())
        self.assertIn("Zero-byte files: 2", out)
        self.assertIn("Z 1.JPEG", out)

    def test_malformed_hash_cache_entries_are_ignored(self):
        """R8/S11: non-list or short entries are re-hashed instead of crashing."""
        data = make_jpeg("2024:09:14 10:00:00")
        write(self.root / "A.JPEG", data)
        write(self.root / "A 1.JPEG", data)
        self.cache.write_text(self.mod.json.dumps({"A.JPEG": 5, "A 1.JPEG": [len(data)]}))
        code, out = self.run_tool("--apply")
        self.assertEqual(code, 0, out)
        self.assertTrue((self.root / "_duplicates" / "A 1.JPEG").exists())


class TestExif(unittest.TestCase):
    def setUp(self):
        self.mod = load_module()

    def test_reads_datetime_original(self):
        """S1: pure-Python EXIF parsing returns DateTimeOriginal."""
        with tempfile.TemporaryDirectory() as tmp:
            path = write(Path(tmp) / "a.jpg", make_jpeg("2024:09:14 10:20:30"))
            self.assertEqual(self.mod.exif_date(str(path)), datetime(2024, 9, 14, 10, 20, 30))

    def test_mdls_plist_is_parsed_whatever_the_locale(self):
        """S1: mdls output (ISO date in a plist, UTC) becomes a naive local datetime."""
        plist = (b'<?xml version="1.0" encoding="UTF-8"?><plist version="1.0"><dict>'
                 b'<key>kMDItemContentCreationDate</key><date>2024-09-22T18:57:51Z</date></dict></plist>')
        done = mock.Mock(stdout=plist)
        with mock.patch.object(self.mod.shutil, "which", return_value="/usr/bin/mdls"), \
                mock.patch.object(self.mod.subprocess, "run", return_value=done):
            value = self.mod.mdls_date("/x")
        expected = datetime(2024, 9, 22, 18, 57, 51, tzinfo=self.mod.timezone.utc).astimezone().replace(tzinfo=None)
        self.assertEqual(value, expected)
        with mock.patch.object(self.mod.shutil, "which", return_value="/usr/bin/mdls"), \
                mock.patch.object(self.mod.subprocess, "run", return_value=mock.Mock(stdout=b"garbage")):
            self.assertIsNone(self.mod.mdls_date("/x"))

    def test_garbage_and_zero_dates_give_none(self):
        """S1: files without usable EXIF fall through to the next source."""
        with tempfile.TemporaryDirectory() as tmp:
            self.assertIsNone(self.mod.exif_date(str(write(Path(tmp) / "a.jpg", b"not a jpeg"))))
            self.assertIsNone(self.mod.exif_date(str(write(Path(tmp) / "b.jpg", make_jpeg("0000:00:00 00:00:00")))))
            self.assertIsNone(self.mod.exif_date(str(write(Path(tmp) / "c.jpg", b"\xff\xd8\xff\xd9"))))


class TestVideoDate(unittest.TestCase):
    def setUp(self):
        self.mod = load_module()
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp = Path(tmp.name)

    def date_of(self, data, name="v.mov"):
        return self.mod.video_date(str(write(self.tmp / name, data)))

    def test_mvhd_version_0(self):
        """S13: mvhd v0 (32-bit) creation_time, UTC converted to local."""
        self.assertEqual(self.date_of(make_video(utc_ts("2022-06-07 08:09:10"))), local_naive("2022-06-07 08:09:10"))

    def test_mvhd_version_1(self):
        """S13: mvhd v1 (64-bit) creation_time."""
        data = make_video(utc_ts("2021-01-02 03:04:05"), version=1)
        self.assertEqual(self.date_of(data), local_naive("2021-01-02 03:04:05"))

    def test_64_bit_largesize_mdat_is_skipped(self):
        """S13: a box with size == 1 uses a 64-bit largesize and is skipped by seeking."""
        data = make_video(utc_ts("2020-02-03 04:05:06"), large_mdat=True)
        self.assertEqual(self.date_of(data), local_naive("2020-02-03 04:05:06"))

    def test_size_zero_moov_runs_to_end_of_file(self):
        """S13: a last box with size 0 extends to the end of the file."""
        data = make_video(utc_ts("2019-05-06 07:08:09"))
        moov_at = data.index(b"moov") - 4
        data = data[:moov_at] + struct.pack(">I", 0) + data[moov_at + 4:]
        self.assertEqual(self.date_of(data), local_naive("2019-05-06 07:08:09"))

    def test_zero_pre_2000_and_future_are_missing(self):
        """S13: creation_time 0, before 2000-01-01 or in the future counts as missing."""
        self.assertIsNone(self.date_of(make_video(0)))
        self.assertIsNone(self.date_of(make_video(utc_ts("1999-12-30 00:00:00"))))
        self.assertIsNone(self.date_of(make_video(int(time.time()) + 10 * 86400)))

    def test_truncated_and_garbage_are_missing_without_crash(self):
        """S13: parse errors mean missing, never an abort."""
        good = make_video(utc_ts("2022-06-07 08:09:10"))
        self.assertIsNone(self.date_of(good[:-60]))
        self.assertIsNone(self.date_of(b"\xde\xad\xbe\xef" * 50))
        self.assertIsNone(self.date_of(b""))
        self.assertIsNone(self.date_of(box(b"moov", struct.pack(">I4s", 5, b"mvhd"))))
        self.assertIsNone(self.mod.video_date(str(self.tmp / "missing.mov")))

    def test_quicktime_creationdate_beats_mvhd(self):
        """S13: com.apple.quicktime.creationdate (with offset) wins over mvhd."""
        data = make_video(utc_ts("2022-06-07 08:09:10"), extra_moov=qt_meta("2018-03-04T10:20:30+0100"))
        expected = datetime(2018, 3, 4, 9, 20, 30, tzinfo=timezone.utc).astimezone().replace(tzinfo=None)
        self.assertEqual(self.date_of(data), expected)

    def test_bad_quicktime_creationdate_falls_back_to_mvhd(self):
        """S13: an unparsable creationdate string does not hide mvhd."""
        data = make_video(utc_ts("2022-06-07 08:09:10"), extra_moov=qt_meta("not a date"))
        self.assertEqual(self.date_of(data), local_naive("2022-06-07 08:09:10"))


class TestVideoAndNoDate(OrganizeTestCase):
    def test_video_goes_to_its_month_with_source_video(self):
        """S13: a video with mvhd goes to YYYY/MM and counts as source video."""
        write(self.root / "V.MOV", make_video(utc_ts("2022-06-15 12:00:00")), mtime=ts("2001-01-01 00:00:00"))
        _, out = self.run_tool("--apply")
        self.assertTrue((self.root / "2022" / "06" / "V.MOV").exists())
        self.assertIn("video=1", out)

    def test_video_without_date_uses_mdls_then_sin_fecha(self):
        """S13: order is parser, mdls, untrusted."""
        write(self.root / "A.MP4", b"nothing", mtime=ts("2001-01-01 00:00:00"))
        write(self.root / "B.MP4", b"nothing else", mtime=ts("2001-01-01 00:00:00"))
        self.mdls_mock.side_effect = lambda path: datetime(2017, 7, 8, 9, 0, 0) if path.endswith("A.MP4") else None
        _, out = self.run_tool("--apply")
        self.assertTrue((self.root / "2017" / "07" / "A.MP4").exists())
        self.assertTrue((self.root / "Sin fecha" / "B.MP4").exists())

    def test_jpeg_with_birth_time_mdls_goes_to_sin_fecha_and_is_counted(self):
        """S14: no EXIF and mdls equal to birth time is untrusted: Sin fecha, reported."""
        path = write(self.root / "wa.jpeg", b"whatsapp", mtime=ts("2019-03-05 12:00:00"))
        birth = getattr(os.stat(path), "st_birthtime", None)
        if birth is None:
            self.skipTest("no st_birthtime on this platform")
        self.mdls_mock.return_value = datetime.fromtimestamp(birth)
        _, out = self.run_tool("--apply")
        self.assertTrue((self.root / "Sin fecha" / "wa.jpeg").exists())
        self.assertIn("No capture date: 1 -> Sin fecha", out)

    def test_order_independence_with_sin_fecha_and_root_twin_is_duplicate(self):
        """S14/S10: a root file identical to one in Sin fecha goes to _duplicates; batch order is irrelevant."""
        def build(base):
            write(base / "a.png", b"same-bytes", mtime=ts("2019-03-05 12:00:00"))
            write(base / "b.png", b"same-bytes", mtime=ts("2019-03-05 12:00:00"))
            write(base / "good.JPEG", make_jpeg("2024:09:14 10:00:00"))
            write(base / "nodate.png", b"other", mtime=ts("2019-03-05 12:00:00"))
        build(self.root)
        self.run_tool("--apply", "--no-date")
        # a.png/b.png are twins but --no-date moved only keepers; now the extras batch
        self.assertTrue((self.root / "Sin fecha" / "a.png").exists())
        self.assertTrue((self.root / "b.png").exists())
        self.run_tool("--apply", "--extras")
        self.assertTrue((self.root / "_duplicates" / "b.png").exists())
        self.run_tool("--apply", "--year", "2024")
        first = snapshot(self.root)
        other = self.work / "vol2"
        other.mkdir()
        build(other)
        argv = ["--plan", str(self.work / "out" / "p2.csv"), "--hash-cache", str(self.work / "out" / "h2.json")]
        for batch in (["--year", "2024"], ["--extras"], ["--no-date"]):
            with contextlib.redirect_stdout(io.StringIO()):
                self.mod.main([str(other), "--apply"] + batch + argv)
        self.assertEqual(snapshot(other), first)

    def test_second_apply_is_a_no_op_with_sin_fecha(self):
        """S14/S6: idempotent; files already in Sin fecha are left alone."""
        write(self.root / "old.png", b"png", mtime=ts("2019-03-05 12:00:00"))
        self.run_tool("--apply")
        before = snapshot(self.root)
        _, out = self.run_tool("--apply")
        self.assertEqual(snapshot(self.root), before)
        self.assertIn("Nothing to move.", out)

    def test_undo_restores_tree_and_removes_created_sin_fecha_only(self):
        """S14/R6: undo restores the exact tree; Sin fecha is removed only when the tool created it."""
        write(self.root / "old.png", b"png", mtime=ts("2019-03-05 12:00:00"))
        before = snapshot(self.root)
        self.run_tool("--apply")
        self.assertTrue((self.root / "Sin fecha").is_dir())
        self.run_tool("--undo", str(self.undo_log), with_root=False)
        self.assertEqual(snapshot(self.root), before)

    def test_undo_keeps_a_pre_existing_sin_fecha(self):
        """S14/R6: a Sin fecha folder that existed before the run survives undo."""
        write(self.root / "Sin fecha" / "keep.png", b"keep")
        write(self.root / "old.png", b"png", mtime=ts("2019-03-05 12:00:00"))
        before = snapshot(self.root)
        self.run_tool("--apply")
        self.run_tool("--undo", str(self.undo_log), with_root=False)
        self.assertEqual(snapshot(self.root), before)

    def test_year_batch_never_includes_sin_fecha_files(self):
        """S14/S8: --year moves only trusted-date files."""
        write(self.root / "old.png", b"png", mtime=ts("2019-03-05 12:00:00"))
        write(self.root / "g.JPEG", make_jpeg("2019:03:05 10:00:00"))
        self.run_tool("--apply", "--year", "2019")
        self.assertTrue((self.root / "2019" / "03" / "g.JPEG").exists())
        self.assertTrue((self.root / "old.png").exists())
        self.assertFalse((self.root / "Sin fecha").exists())

    def test_no_date_batch_moves_only_untrusted_files(self):
        """S14: --no-date moves only the files with no trusted date (no duplicates, no .aae)."""
        write(self.root / "old.png", b"png", mtime=ts("2019-03-05 12:00:00"))
        write(self.root / "g.JPEG", make_jpeg("2019:03:05 10:00:00"))
        write(self.root / "x.aae", b"aae")
        self.run_tool("--apply", "--no-date")
        self.assertTrue((self.root / "Sin fecha" / "old.png").exists())
        self.assertTrue((self.root / "g.JPEG").exists())
        self.assertTrue((self.root / "x.aae").exists())

    def test_no_date_is_mutually_exclusive_with_year_and_extras(self):
        """S14: --no-date cannot be combined with --year or --extras."""
        write(self.root / "old.png", b"png")
        for other in (["--year", "2019"], ["--extras"]):
            with self.assertRaises(SystemExit) as raised:
                self.run_tool("--no-date", *other)
            self.assertEqual(raised.exception.code, 2)
        self.assertTrue((self.root / "old.png").exists())


class TestTvCopies(OrganizeTestCase):
    """S15-S20: --tv-copies builds ROOT/TV/<YYYY>/ with small JPEG copies; originals never change."""

    def setUp(self):
        super().setUp()

        def fake_copy(src, dst):
            Path(dst).write_bytes(b"small:" + os.path.basename(src).encode())
            return True

        self.tv = mock.patch.object(self.mod, "sips_tv_copy", side_effect=fake_copy)
        self.tv_mock = self.tv.start()
        self.addCleanup(self.tv.stop)

    def originals(self):
        """Sources with their bytes and mtime, to prove they are never touched."""
        found = {}
        for path in sorted(self.root.rglob("*")):
            if path.is_file() and "TV" not in path.relative_to(self.root).parts[:1]:
                found[str(path)] = (path.read_bytes(), path.stat().st_mtime_ns)
        return found

    def copies(self):
        tv = self.root / "TV"
        return sorted(str(p.relative_to(tv)) for p in tv.rglob("*") if p.is_file() and not p.name.startswith("."))

    def test_dry_run_reports_counts_and_writes_nothing(self):
        """S18: no --apply -> no TV folder, no conversion; per-year estimate printed."""
        write(self.root / "2018/05/a.jpg", make_jpeg("2018:05:14 10:30:00"))
        write(self.root / "2018/06/b.jpg", make_jpeg("2018:06:01 08:00:00"))
        write(self.root / "2019/01/c.png", b"png", mtime=ts("2019-01-02 03:04:05"))
        before = snapshot(self.root)
        code, out = self.run_tool("--tv-copies")
        self.assertEqual(code, 0)
        self.assertEqual(snapshot(self.root), before)
        self.assertFalse((self.root / "TV").exists())
        self.tv_mock.assert_not_called()
        self.assertIn("To create: 3", out)
        self.assertIn("  2018: 2", out)
        self.assertIn("  2019: 1", out)
        self.assertIn("Dry run", out)

    def test_apply_copies_only_photos_from_year_month_and_sin_fecha(self):
        """S15: photos only, from YYYY/MM and Sin fecha; everything else is never read."""
        write(self.root / "2018/05/a.JPG", make_jpeg("2018:05:14 10:30:00"))
        write(self.root / "2018/05/b.HEIC", b"heic", mtime=ts("2018-05-02 00:00:00"))
        write(self.root / "2018/05/c.png", b"png", mtime=ts("2018-05-03 00:00:00"))
        write(self.root / "2018/05/d.heif", b"heif", mtime=ts("2018-05-04 00:00:00"))
        write(self.root / "2018/05/e.jpeg", b"jpeg", mtime=ts("2018-05-05 00:00:00"))
        write(self.root / "2018/05/v.mov", make_video(1526293800))
        write(self.root / "2018/05/x.aae", b"aae")
        write(self.root / "2018/05/g.gif", b"gif")
        write(self.root / "2018/05/.hidden.jpg", b"h")
        write(self.root / "2018/05/$skip.jpg", b"h")
        write(self.root / "2018/.hid/05/z.jpg", b"z")
        write(self.root / "Sin fecha/s.jpg", b"s", mtime=ts("2020-01-01 00:00:00"))
        write(self.root / "Sin fecha/s.mp4", b"mp4")
        write(self.root / "_duplicates/dup.jpg", b"d")
        write(self.root / "_aae/side.jpg", b"a")
        write(self.root / "$RECYCLE.BIN/r.jpg", b"r")
        write(self.root / "System Volume Information/i.jpg", b"i")
        write(self.root / ".Trash/t.jpg", b"t")
        write(self.root / "loose.jpg", b"loose")
        write(self.root / "TV/2018/old.jpg", b"old")
        before = self.originals()
        code, _out = self.run_tool("--tv-copies", "--apply")
        self.assertEqual(code, 0)
        sources = sorted(os.path.relpath(call.args[0], self.root) for call in self.tv_mock.call_args_list)
        self.assertEqual(sources, sorted([
            "2018/05/a.JPG", "2018/05/b.HEIC", "2018/05/c.png", "2018/05/d.heif",
            "2018/05/e.jpeg", "Sin fecha/s.jpg"]))
        self.assertEqual(self.originals(), before)
        self.assertTrue((self.root / "TV/2018/old.jpg").exists())
        self.assertEqual(len([c for c in self.copies() if c.startswith("2018/")]), 6)  # 5 new + old.jpg
        self.assertEqual(len([c for c in self.copies() if c.startswith("Sin fecha/")]), 1)

    def test_filenames_sort_chronologically(self):
        """S17: dated name, YYYY-MM name without a trusted date, bare stem in Sin fecha."""
        write(self.root / "2018/05/IMG_1.jpg", make_jpeg("2018:05:14 10:30:00"))
        write(self.root / "2018/05/IMG_2.png", b"png", mtime=ts("2018-05-20 00:00:00"))
        write(self.root / "Sin fecha/IMG_3.jpg", b"s", mtime=ts("2020-01-01 00:00:00"))
        code, _out = self.run_tool("--tv-copies", "--apply")
        self.assertEqual(code, 0)
        self.assertEqual(self.copies(), [
            "2018/2018-05 IMG_2.jpg", "2018/2018-05-14 10.30.00 IMG_1.jpg", "Sin fecha/IMG_3.jpg"])

    def test_name_collisions_get_the_namer_suffix(self):
        """S17: two sources with the same date and stem never overwrite each other."""
        stamp = make_jpeg("2018:05:14 10:30:00")
        write(self.root / "2018/05/A.jpg", stamp)
        write(self.root / "2018/06/A.jpg", stamp + b"\0")
        self.run_tool("--tv-copies", "--apply")
        self.assertEqual(self.copies(), [
            "2018/2018-05-14 10.30.00 A (2).jpg", "2018/2018-05-14 10.30.00 A.jpg"])

    def test_existing_target_is_never_overwritten(self):
        """S16: a file already at the target name stays as it is; the copy takes " (2)"."""
        write(self.root / "2018/05/A.jpg", make_jpeg("2018:05:14 10:30:00"))
        keep = write(self.root / "TV/2018/2018-05-14 10.30.00 A.jpg", b"precious")
        self.run_tool("--tv-copies", "--apply")
        self.assertEqual(keep.read_bytes(), b"precious")
        self.assertTrue((self.root / "TV/2018/2018-05-14 10.30.00 A (2).jpg").exists())

    def test_second_run_creates_nothing(self):
        """S18: idempotent through the manifest; originals untouched."""
        write(self.root / "2018/05/a.jpg", make_jpeg("2018:05:14 10:30:00"))
        write(self.root / "Sin fecha/s.jpg", b"s", mtime=ts("2020-01-01 00:00:00"))
        before = self.originals()
        self.run_tool("--tv-copies", "--apply")
        first = self.copies()
        self.assertEqual(self.tv_mock.call_count, 2)
        self.assertTrue((self.root / "TV/.tv-manifest.jsonl").is_file())
        code, out = self.run_tool("--tv-copies", "--apply")
        self.assertEqual(code, 0)
        self.assertEqual(self.tv_mock.call_count, 2)
        self.assertEqual(self.copies(), first)
        self.assertIn("To create: 0", out)
        self.assertIn("Already done: 2", out)
        code, out = self.run_tool("--tv-copies")
        self.assertIn("To create: 0", out)
        self.assertEqual(self.originals(), before)

    def test_deleted_copy_is_recreated(self):
        """S18: the manifest skips a source only while its copy still exists."""
        write(self.root / "2018/05/a.jpg", make_jpeg("2018:05:14 10:30:00"))
        self.run_tool("--tv-copies", "--apply")
        (self.root / "TV/2018/2018-05-14 10.30.00 a.jpg").unlink()
        self.run_tool("--tv-copies", "--apply")
        self.assertEqual(self.copies(), ["2018/2018-05-14 10.30.00 a.jpg"])

    def test_one_failure_is_reported_and_the_run_continues(self):
        """S19: a failed conversion is listed and skipped; exit 0 while something was converted."""
        write(self.root / "2018/05/bad.jpg", b"bad", mtime=ts("2018-05-01 00:00:00"))
        write(self.root / "2018/05/good.jpg", b"good", mtime=ts("2018-05-02 00:00:00"))
        real = self.tv_mock.side_effect

        def flaky(src, dst):
            return False if "bad" in src else real(src, dst)

        self.tv_mock.side_effect = flaky
        code, out = self.run_tool("--tv-copies", "--apply")
        self.assertEqual(code, 0)
        self.assertIn("Failed: 1", out)
        self.assertIn("bad.jpg", out)
        self.assertEqual(self.copies(), ["2018/2018-05 good.jpg"])
        self.tv_mock.side_effect = real
        self.run_tool("--tv-copies", "--apply")  # the failed one is retried, not remembered
        self.assertEqual(self.copies(), ["2018/2018-05 bad.jpg", "2018/2018-05 good.jpg"])

    def test_every_conversion_failing_is_a_non_zero_exit(self):
        """S19: exit 1 only when every conversion failed."""
        write(self.root / "2018/05/a.jpg", b"a", mtime=ts("2018-05-01 00:00:00"))
        self.tv_mock.side_effect = lambda src, dst: False
        code, out = self.run_tool("--tv-copies", "--apply")
        self.assertEqual(code, 1)
        self.assertIn("Failed: 1", out)

    def test_mutually_exclusive_options(self):
        """S20: --tv-copies conflicts with --undo, the batch flags and --convert-heic."""
        for other in (["--year", "2018"], ["--extras"], ["--no-date"], ["--convert-heic"]):
            with self.assertRaises(SystemExit) as raised:
                self.run_tool("--tv-copies", *other)
            self.assertEqual(raised.exception.code, 2)
        with self.assertRaises(SystemExit) as raised:
            self.run_tool("--tv-copies", "--undo", str(self.undo_log), with_root=False)
        self.assertEqual(raised.exception.code, 2)

    def test_help_documents_tv_copies(self):
        """S20: --help describes the mode."""
        out = io.StringIO()
        with contextlib.redirect_stdout(out), self.assertRaises(SystemExit):
            self.mod.main(["--help"])
        self.assertIn("--tv-copies", out.getvalue())
        self.assertIn("1920", out.getvalue())

    def test_default_run_still_dry_runs_the_original_way(self):
        """Regression: with no flags the tool still only reports a YYYY/MM plan."""
        write(self.root / "p.jpg", make_jpeg("2018:05:14 10:30:00"))
        before = snapshot(self.root)
        code, out = self.run_tool()
        self.assertEqual(code, 0)
        self.assertEqual(snapshot(self.root), before)
        self.assertIn("DRY RUN", out)
        self.assertIn("To move: 1", out)
        self.assertFalse((self.root / "TV").exists())
        self.tv_mock.assert_not_called()


class TestSipsTvCopy(unittest.TestCase):
    """S16: the real sips_tv_copy builds the right command (sips mocked)."""

    def setUp(self):
        self.mod = load_module()
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)
        self.src = write(self.dir / "in.heic", b"heic")
        self.calls = []

    def runner(self, width, height, returncode=0):
        def fake(cmd, **_kw):
            self.calls.append(cmd)
            if "-g" in cmd:
                return mock.Mock(returncode=0, stdout="x\n  pixelWidth: %d\n  pixelHeight: %d\n" % (width, height))
            Path(cmd[cmd.index("--out") + 1]).write_bytes(b"jpeg")
            return mock.Mock(returncode=returncode, stdout="")
        return mock.patch.object(self.mod.subprocess, "run", side_effect=fake)

    def convert_cmd(self):
        return [c for c in self.calls if "--out" in c][0]

    def test_large_image_is_resized_to_1920_at_quality_85(self):
        dst = self.dir / "out.jpg"
        with self.runner(4032, 3024):
            self.assertTrue(self.mod.sips_tv_copy(str(self.src), str(dst)))
        cmd = self.convert_cmd()
        self.assertEqual(cmd[:7], ["sips", "-s", "format", "jpeg", "-s", "formatOptions", "85"])
        self.assertEqual(cmd[cmd.index("-Z") + 1], "1920")
        self.assertEqual(dst.read_bytes(), b"jpeg")
        self.assertEqual(sorted(p.name for p in self.dir.iterdir()), ["in.heic", "out.jpg"])

    def test_small_image_is_never_upscaled(self):
        """sips -Z upscales (verified: 100x50 became 1920x960), so -Z is left out."""
        with self.runner(1920, 1080):
            self.assertTrue(self.mod.sips_tv_copy(str(self.src), str(self.dir / "out.jpg")))
        self.assertNotIn("-Z", self.convert_cmd())

    def test_failure_leaves_no_partial_and_existing_target_is_kept(self):
        dst = self.dir / "out.jpg"
        with self.runner(100, 100, returncode=1):
            self.assertFalse(self.mod.sips_tv_copy(str(self.src), str(dst)))
        self.assertEqual(sorted(p.name for p in self.dir.iterdir()), ["in.heic"])
        dst.write_bytes(b"mine")
        with self.runner(100, 100):
            self.assertFalse(self.mod.sips_tv_copy(str(self.src), str(dst)))
        self.assertEqual(dst.read_bytes(), b"mine")
        self.assertEqual(sorted(p.name for p in self.dir.iterdir()), ["in.heic", "out.jpg"])

    def test_unreadable_size_fails_without_converting(self):
        def fake(cmd, **_kw):
            self.calls.append(cmd)
            return mock.Mock(returncode=1, stdout="")
        with mock.patch.object(self.mod.subprocess, "run", side_effect=fake):
            self.assertFalse(self.mod.sips_tv_copy(str(self.src), str(self.dir / "out.jpg")))
        self.assertEqual([c for c in self.calls if "--out" in c], [])


if __name__ == "__main__":
    unittest.main()
