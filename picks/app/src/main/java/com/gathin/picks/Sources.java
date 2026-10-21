package com.gathin.picks;

import java.util.List;
import com.gathin.picks.Models.*;

public final class Sources {
    private Sources() {}
    public interface Tmdb {
        List<Title> trending() throws Exception;
        List<Title> popular() throws Exception;
        List<Title> animeFallback() throws Exception;
        Title match(Anime anime) throws Exception;
        List<Option> homeOptions(Title title) throws Exception;
        String imdb(Title title) throws Exception;
    }
    public interface Availability {
        // null means not yet looked up (missing key, exhausted budget, or a failed source).
        List<Option> lookup(Title title) throws Exception;
    }
    public interface Ratings { String lookup(Title title) throws Exception; }
    public interface AnimeFeed { List<Anime> fetch() throws Exception; }
}
