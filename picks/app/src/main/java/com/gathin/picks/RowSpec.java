package com.gathin.picks;

import java.util.*;

/** What one row of the screen shows and where its titles come from. */
public final class RowSpec {
    public static final int TRENDING = 0, ANIME = 1, DISCOVER = 2;

    /** Stable across tabs: a feed shown on two tabs shares one loaded row. */
    public final String id, heading;
    public final int kind;
    /** Non-empty when every title is known to be on this service in Mexico (a per-service discover). */
    public final String service;
    public final List<Discover> discovers;

    public RowSpec(String id, String heading, int kind, String service, List<Discover> discovers) {
        this.id = id;
        this.heading = heading;
        this.kind = kind;
        this.service = service;
        this.discovers = Collections.unmodifiableList(new ArrayList<>(discovers));
    }
}
