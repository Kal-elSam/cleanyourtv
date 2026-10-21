package com.gathin.picks;

import java.util.List;
import java.util.Map;
import com.gathin.picks.Models.*;

public final class Sources {
    private Sources() {}
    public interface Tmdb {
        List<Title> trending() throws Exception;
        /** Several pages of one discover query, current-year titles first, without repeats. */
        List<Title> discover(Discover discover) throws Exception;
        List<Title> animeFallback() throws Exception;
        /** Genre id to Spanish name, movies and series merged; empty when unavailable. */
        Map<Integer, String> genres();
        /** Household service key to its provider logo URL in Mexico; empty when unavailable. */
        Map<String, String> logos();
        Title match(Anime anime) throws Exception;
        /** Flatrate household offers in Mexico and the VPN countries (links are empty). */
        List<Option> watchOptions(Title title) throws Exception;
        String imdb(Title title) throws Exception;
    }
    /** Streaming Availability: only asked for when the user picks a title, to get the deep link. */
    public interface Availability {
        // null means not looked up (missing key, exhausted budget, or a failed source).
        List<Option> lookup(Title title) throws Exception;
    }
    public interface Ratings { String lookup(Title title) throws Exception; }
    public interface AnimeFeed { List<Anime> fetch() throws Exception; }
}
