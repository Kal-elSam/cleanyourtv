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

        public Title(int id, String type, String name, String poster, String score, double popularity) {
            this.id = id;
            this.type = type;
            this.name = name;
            this.poster = poster;
            this.score = score;
            this.popularity = popularity;
        }

        public String key() { return type + "/" + id; }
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
        public Card(Title title, Choice choice, String ratings) {
            this.title = title;
            this.choice = choice;
            this.ratings = ratings;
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
