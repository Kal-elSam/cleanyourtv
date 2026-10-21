package com.gathin.picks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class Models {
    private Models() {}

    public static final class Title {
        public final int id;
        public final String type, name, poster, score;
        public final double popularity;
        /** Release year from TMDB, 0 when unknown. */
        public final int year;
        public final List<Integer> genres;
        /** TMDB vote average (0 when unrated); drives the minimum-rating filter. */
        public final double rating;
        /** TMDB backdrop path such as "/abc.jpg", empty when the title has none. */
        public final String backdropPath;
        public final String overview;

        public Title(int id, String type, String name, String poster, String score, double popularity) {
            this(id, type, name, poster, score, popularity, 0, Collections.emptyList());
        }

        public Title(int id, String type, String name, String poster, String score, double popularity,
                     int year, List<Integer> genres) {
            this(id, type, name, poster, score, popularity, year, genres, 0, "", "");
        }

        public Title(int id, String type, String name, String poster, String score, double popularity,
                     int year, List<Integer> genres, double rating, String backdropPath, String overview) {
            this.rating = rating;
            this.backdropPath = backdropPath;
            this.overview = overview;
            this.year = year;
            this.genres = Collections.unmodifiableList(new ArrayList<>(genres));
            this.id = id;
            this.type = type;
            this.name = name;
            this.poster = poster;
            this.score = score;
            this.popularity = popularity;
        }

        public String key() { return type + "/" + id; }

        public static final String IMAGE_BASE = "https://image.tmdb.org/t/p/";

        /** Full-bleed hero backdrop (1280 px wide), empty when TMDB has no backdrop. */
        public String heroUrl() { return backdropPath.isEmpty() ? "" : IMAGE_BASE + "w1280" + backdropPath; }

        /** Landscape card art: a 780 px backdrop, else the poster, else nothing. */
        public String cardArt() { return backdropPath.isEmpty() ? poster : IMAGE_BASE + "w780" + backdropPath; }

        /** TMDB files anime under animation (16); an animated movie is still a movie. */
        public boolean isAnime() { return type.equals("tv") && genres.contains(16); }
    }

    public static final class Option {
        public final String country, service, link;
        public Option(String country, String service, String link) {
            this.country = country;
            this.service = service;
            this.link = link;
        }
    }

    public static final class Choice {
        public final Option option;
        public Choice(Option option) { this.option = option; }
        public boolean vpn() { return !"mx".equals(option.country); }
        public String label() {
            return vpn() ? "Vía VPN: " + Rules.countryName(option.country) : "Disponible aquí";
        }
    }

    public static final class Anime {
        public final String source, name, poster, score;
        public final int rank;
        public final List<String> aliases;
        public Anime(String source, int rank, String name, String poster, String score, List<String> aliases) {
            this.source = source;
            this.rank = rank;
            this.name = name;
            this.poster = poster;
            this.score = score;
            this.aliases = Collections.unmodifiableList(new ArrayList<>(aliases));
        }
    }

    public static final class Card {
        public final Title title;
        public final Choice choice;
        public final String ratings;
        /** Every known way to watch the title; filters re-choose among these. */
        public final List<Option> options;
        public Card(Title title, Choice choice, String ratings) {
            this(title, choice, ratings, Collections.singletonList(choice.option));
        }
        public Card(Title title, Choice choice, String ratings, List<Option> options) {
            this.title = title;
            this.choice = choice;
            this.ratings = ratings;
            this.options = Collections.unmodifiableList(new ArrayList<>(options));
        }
        public boolean sameContent(Card other) {
            return title.key().equals(other.title.key()) && title.name.equals(other.title.name)
                && title.poster.equals(other.title.poster) && ratings.equals(other.ratings)
                && choice.option.country.equals(other.choice.option.country)
                && choice.option.service.equals(other.choice.option.service)
                && choice.option.link.equals(other.choice.option.link);
        }
    }
}
