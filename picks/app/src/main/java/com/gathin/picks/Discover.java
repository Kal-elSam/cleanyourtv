package com.gathin.picks;

/** One TMDB discover query, described without any network or Android type. */
public final class Discover {
    public final String type, service, languages;
    public final int genre;
    public final boolean liveAction, currentYearOnly;

    public Discover(String type) { this(type, "", "", 0, false, false); }

    private Discover(String type, String service, String languages, int genre, boolean liveAction, boolean currentYearOnly) {
        this.type = type;
        this.service = service;
        this.languages = languages;
        this.genre = genre;
        this.liveAction = liveAction;
        this.currentYearOnly = currentYearOnly;
    }

    /** A household service key, or {@link WatchProviders#HOUSEHOLD}; anything else would run unfiltered, so it is refused. */
    public Discover service(String service) {
        if (WatchProviders.idsParam(service).isEmpty()) throw new IllegalArgumentException("Unknown service " + service);
        return new Discover(type, service, languages, genre, liveAction, currentYearOnly);
    }
    /** Original languages, pipe-separated as TMDB expects (an OR). */
    public Discover languages(String languages) { return new Discover(type, service, languages, genre, liveAction, currentYearOnly); }
    public Discover genre(int genre) { return new Discover(type, service, languages, genre, liveAction, currentYearOnly); }
    /** Excludes animation (genre 16). */
    public Discover liveAction() { return new Discover(type, service, languages, genre, true, currentYearOnly); }
    public Discover currentYearOnly() { return new Discover(type, service, languages, genre, liveAction, true); }

    /** The query string; a positive {@code year} restricts the release (movie) or first air (series) year. */
    public String query(int year) {
        StringBuilder query = new StringBuilder();
        if (!service.isEmpty()) {
            query.append("watch_region=MX&with_watch_providers=").append(TmdbSource.encode(WatchProviders.idsParam(service)))
                .append("&with_watch_monetization_types=flatrate&");
        }
        if (!languages.isEmpty()) query.append("with_original_language=").append(TmdbSource.encode(languages)).append('&');
        if (genre > 0) query.append("with_genres=").append(genre).append('&');
        if (liveAction) query.append("without_genres=16&");
        query.append("sort_by=popularity.desc");
        if (year > 0) query.append(type.equals("movie") ? "&primary_release_year=" : "&first_air_date_year=").append(year);
        return query.toString();
    }
}
