package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.music.engine.gmus.GmusTimelineData;
import net.gahvila.gahvilacore.music.engine.model.Song;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

/**
 * Canonical GMUS tag normalization, categorization, and UI mood/genre filter chips.
 * <p>
 * Honors explicit {@code category:value} tags documented in the GMUS v1 format spec §8,
 * normalizes bare shorthand aliases (e.g. {@code "vocaloid"} -> {@code "genre:vocaloid"}),
 * and provides graceful metadata/BPM heuristics for legacy untagged {@code .nbs} tracks.
 */
public final class GmusTagTaxonomy {

    public enum Category {
        GENRE("genre", 4.0),
        MOOD("mood", 3.0),
        ENERGY("energy", 2.0),
        LANG("lang", 1.6),
        VOCAL("vocal", 2.2),
        ORIGIN("origin", 2.0),
        ERA("era", 1.2),
        OTHER("tag", 1.5);

        private final String prefix;
        private final double baseWeight;

        Category(String prefix, double baseWeight) {
            this.prefix = prefix;
            this.baseWeight = baseWeight;
        }

        public String prefix() {
            return prefix;
        }

        public double baseWeight() {
            return baseWeight;
        }
    }

    public enum FilterChip {
        ALL("all", "Kaikki", "All"),
        CHILL("chill", "Chill", "Chill"),
        ENERGETIC("energetic", "Energia", "Energize"),
        VOCALOID("vocaloid", "Vocaloid", "Vocaloid"),
        GAME("game", "Pelit", "Games"),
        ANIME("anime", "Anime", "Anime"),
        ROCK("rock", "Rock", "Rock"),
        METAL("metal", "Metalli", "Metal"),
        POP("pop", "Pop", "Pop"),
        ELECTRONIC("electronic", "Elektro", "Electro"),
        CLASSICAL("classical", "Klassinen", "Classical"),
        SOUNDTRACK("soundtrack", "OST", "OST"),
        JAZZ("jazz", "Jazz", "Jazz"),
        HIPHOP("hiphop", "Hip-Hop", "Hip-Hop"),
        MELANCHOLIC("melancholic", "Haikea", "Sad"),
        EPIC("epic", "Eeppinen", "Epic"),
        HAPPY("happy", "Iloinen", "Happy"),
        LYRICS("lyrics", "Lyriikat", "Lyrics");

        private final String id;
        private final String labelFi;
        private final String labelEn;

        FilterChip(String id, String labelFi, String labelEn) {
            this.id = id;
            this.labelFi = labelFi;
            this.labelEn = labelEn;
        }

        public String id() {
            return id;
        }

        public String label(Language lang) {
            return lang == Language.EN ? labelEn : labelFi;
        }

        public static FilterChip fromId(@Nullable String raw) {
            if (raw == null || raw.isBlank()) return ALL;
            for (FilterChip chip : values()) {
                if (chip.id.equalsIgnoreCase(raw.trim())) {
                    return chip;
                }
            }
            return ALL;
        }
    }

    private static final Map<Song, Set<String>> NORMALIZED_TAG_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final Pattern BPM_TAG_PATTERN = Pattern.compile("^\\d{2,3}bpm$");

    private static final Set<String> IGNORED_TAGS = Set.of(
            "noteblock", "gmus", "nbs", "song", "music", "cover", "audio", "stereo", "mono", "unlisted"
    );

    private static final Map<String, String> BARE_ALIASES = Map.ofEntries(
            // Genres
            Map.entry("vocaloid", "genre:vocaloid"),
            Map.entry("utau", "genre:vocaloid"),
            Map.entry("jpop", "genre:jpop"),
            Map.entry("j-pop", "genre:jpop"),
            Map.entry("pop", "genre:pop"),
            Map.entry("rock", "genre:rock"),
            Map.entry("jrock", "genre:rock"),
            Map.entry("electronic", "genre:electronic"),
            Map.entry("edm", "genre:edm"),
            Map.entry("dnb", "genre:dnb"),
            Map.entry("drum-and-bass", "genre:dnb"),
            Map.entry("drumnbass", "genre:dnb"),
            Map.entry("house", "genre:house"),
            Map.entry("synthwave", "genre:synthwave"),
            Map.entry("chiptune", "genre:chiptune"),
            Map.entry("8bit", "genre:chiptune"),
            Map.entry("classical", "genre:classical"),
            Map.entry("orchestral", "genre:classical"),
            Map.entry("jazz", "genre:jazz"),
            Map.entry("lofi", "genre:lofi"),
            Map.entry("lo-fi", "genre:lofi"),
            Map.entry("hiphop", "genre:hiphop"),
            Map.entry("rap", "genre:hiphop"),
            Map.entry("metal", "genre:metal"),
            Map.entry("folk", "genre:folk"),
            Map.entry("ambient", "genre:ambient"),
            Map.entry("soundtrack", "genre:soundtrack"),
            Map.entry("ost", "genre:soundtrack"),
            Map.entry("eurobeat", "genre:eurobeat"),
            Map.entry("indie", "genre:indie"),
            Map.entry("piano", "genre:piano"),
            // Moods
            Map.entry("chill", "mood:chill"),
            Map.entry("relax", "mood:chill"),
            Map.entry("calm", "mood:chill"),
            Map.entry("cozy", "mood:cozy"),
            Map.entry("energetic", "mood:energetic"),
            Map.entry("energize", "mood:energetic"),
            Map.entry("hype", "mood:energetic"),
            Map.entry("upbeat", "mood:energetic"),
            Map.entry("happy", "mood:happy"),
            Map.entry("melancholic", "mood:melancholic"),
            Map.entry("sad", "mood:sad"),
            Map.entry("epic", "mood:epic"),
            Map.entry("dark", "mood:dark"),
            Map.entry("dreamy", "mood:dreamy"),
            Map.entry("nostalgic", "mood:nostalgic"),
            Map.entry("romantic", "mood:romantic"),
            Map.entry("playful", "mood:playful"),
            Map.entry("focus", "mood:focus"),
            Map.entry("party", "mood:party"),
            // Energy
            Map.entry("low", "energy:low"),
            Map.entry("medium", "energy:medium"),
            Map.entry("high", "energy:high"),
            Map.entry("intense", "energy:intense"),
            // Language & vocals
            Map.entry("instrumental", "lang:instrumental"),
            Map.entry("fi", "lang:fi"),
            Map.entry("finnish", "lang:fi"),
            Map.entry("en", "lang:en"),
            Map.entry("english", "lang:en"),
            Map.entry("jp", "lang:jp"),
            Map.entry("japanese", "lang:jp"),
            Map.entry("ko", "lang:ko"),
            Map.entry("korean", "lang:ko"),
            Map.entry("teto", "vocal:teto"),
            Map.entry("kasane-teto", "vocal:teto"),
            Map.entry("miku", "vocal:miku"),
            Map.entry("hatsune-miku", "vocal:miku"),
            // Origins
            Map.entry("game", "origin:game"),
            Map.entry("gaming", "origin:game"),
            Map.entry("vgm", "origin:game"),
            Map.entry("minecraft", "origin:minecraft"),
            Map.entry("anime", "origin:anime"),
            Map.entry("movie", "origin:movie"),
            Map.entry("cinema", "origin:movie"),
            Map.entry("meme", "origin:meme")
    );

    private GmusTagTaxonomy() {
    }

    /**
     * Normalizes a raw GMUS tag into canonical {@code category:value} format, or returns {@code null}
     * if the tag is blank or a technical filler tag (e.g. {@code noteblock}, {@code 124bpm}).
     */
    public static @Nullable String normalizeTag(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String clean = raw.trim().toLowerCase(Locale.ROOT)
                .replace('_', '-')
                .replaceAll("\\s+", "-");
        if (clean.isEmpty() || IGNORED_TAGS.contains(clean) || BPM_TAG_PATTERN.matcher(clean).matches()) {
            return null;
        }
        int colon = clean.indexOf(':');
        if (colon > 0 && colon < clean.length() - 1) {
            String prefix = clean.substring(0, colon);
            String value = clean.substring(colon + 1);
            if (IGNORED_TAGS.contains(value)) {
                return null;
            }
            return prefix + ":" + value;
        }
        String mapped = BARE_ALIASES.get(clean);
        return mapped != null ? mapped : ("tag:" + clean);
    }

    public static Category categoryOf(String normalizedTag) {
        if (normalizedTag == null) return Category.OTHER;
        int colon = normalizedTag.indexOf(':');
        String prefix = colon > 0 ? normalizedTag.substring(0, colon) : "";
        return switch (prefix) {
            case "genre" -> Category.GENRE;
            case "mood" -> Category.MOOD;
            case "energy" -> Category.ENERGY;
            case "lang" -> Category.LANG;
            case "vocal" -> Category.VOCAL;
            case "origin" -> Category.ORIGIN;
            case "era" -> Category.ERA;
            default -> Category.OTHER;
        };
    }

    /**
     * Extracts normalized recommendation tags for a song, combining explicit GMUS tags
     * with conservative inferred tags (e.g. Vocaloid/Minecraft artists) so untagged songs
     * still participate meaningfully in recommendations and filters.
     */
    public static Set<String> extractNormalizedTags(@Nullable Song song) {
        if (song == null) {
            return Set.of();
        }
        Set<String> cached = NORMALIZED_TAG_CACHE.get(song);
        if (cached != null) {
            return cached;
        }
        Set<String> out = new LinkedHashSet<>();
        GmusTimelineData data = song.getTimelineData();
        if (data != null) {
            for (String raw : data.tags()) {
                String norm = normalizeTag(raw);
                if (norm != null) {
                    out.add(norm);
                }
            }
        }

        // Conservative metadata inference for legacy untagged songs
        String title = song.getMetadata().getTitle() != null ? song.getMetadata().getTitle().toLowerCase(Locale.ROOT) : "";
        String author = song.getMetadata().getOriginalAuthor() != null && !song.getMetadata().getOriginalAuthor().isBlank()
                ? song.getMetadata().getOriginalAuthor().toLowerCase(Locale.ROOT)
                : (song.getMetadata().getAuthor() != null ? song.getMetadata().getAuthor().toLowerCase(Locale.ROOT) : "");
        String album = song.getMetadata().getAlbum() != null ? song.getMetadata().getAlbum().toLowerCase(Locale.ROOT) : "";
        String combined = title + " " + author + " " + album;

        if (containsAny(combined, "miku", "teto", "vocaloid", "inabakumori", "deco*27", "pinocchiop", "kairiki", "kanaria", "gumi", "kagamine", "luka", "ryo (supercell)", "supercell", "wowaka", "sasakure", "nayutalien", "satsuki", "jamie paige", "kikuo", "mitchie m", "livetune", "maretu", "32ki")) {
            out.add("genre:vocaloid");
            if (combined.contains("teto")) out.add("vocal:teto");
            if (combined.contains("miku")) out.add("vocal:miku");
        }
        if (containsAny(combined, "c418", "lena raine", "minecraft", "aaron cherof", "kumi tanioka")) {
            out.add("origin:minecraft");
            out.add("origin:game");
        }
        if (containsAny(combined, "toby fox", "undertale", "deltarune", "zelda", "mario", "pokemon", "kirby", "touhou", "terraria", "hollow knight", "celeste", "stardew", "persona", "sonic", "doom", "halo", "skyrim", "portal", "megalovania", "geometry dash", "genshin", "omori", "final fantasy", "kingdom hearts", "cuphead", "splatoon", "animal crossing", "metal gear")) {
            out.add("origin:game");
            out.add("genre:soundtrack");
        }
        if (containsAny(combined, "dragonforce", "metallica", "iron maiden", "sabaton", "nightwish", "system of a down", "slipknot", "rammstein", "megadeth", "avenged sevenfold")) {
            out.add("genre:metal");
            out.add("genre:rock");
        } else if (containsAny(combined, "linkin park", "nirvana", "queen", "ac/dc", "green day", "foo fighters", "muse", "radiohead", "oasis", "coldplay", "imagine dragons", "red hot chili", "bon jovi")) {
            out.add("genre:rock");
        }
        if (containsAny(combined, "mozart", "beethoven", "chopin", "bach", "vivaldi", "tchaikovsky", "debussy", "liszt", "rachmaninoff", "satie", "paganini", "schubert")) {
            out.add("genre:classical");
            out.add("genre:piano");
        }
        if (containsAny(combined, "hans zimmer", "john williams", "joe hisaishi", "ghibli", "interstellar", "inception", "star wars", "harry potter", "pirates of the caribbean", "lord of the rings", "howard shore", "two steps from hell")) {
            out.add("genre:soundtrack");
            out.add("origin:movie");
        }
        if (containsAny(combined, "yoasobi", "ado", "kenshi yonezu", "radwimps", "king gnu", "creepy nuts", "vaundy", "sawano", "evangelion", "naruto", "attack on titan", "demon slayer", "jujutsu kaisen", "chainsaw man", "bocchi", "oshi no ko", "frieren")) {
            out.add("origin:anime");
            out.add("genre:jpop");
        }
        if (containsAny(combined, "avicii", "alan walker", "marshmello", "daft punk", "deadmau5", "skrillex", "porter robinson", "madeon", "thefatrat", "tobu", "camellia", "pendulum", "kavinsky")) {
            out.add("genre:electronic");
        }
        if (containsAny(combined, "michael jackson", "rick astley", "taylor swift", "the weeknd", "dua lipa", "billie eilish", "lady gaga", "bruno mars", "cher", "abba", "a-ha", "katy perry", "ed sheeran")) {
            out.add("genre:pop");
        }

        // Only infer energy from BPM if song didn't declare an explicit energy:* tag
        boolean hasEnergy = false;
        for (String t : out) {
            if (t.startsWith("energy:")) {
                hasEnergy = true;
                break;
            }
        }
        if (!hasEnergy) {
            double bpm = estimateBpm(song);
            if (bpm > 0) {
                if (bpm < 94.0) out.add("energy:low");
                else if (bpm < 126.0) out.add("energy:medium");
                else if (bpm < 156.0) out.add("energy:high");
                else out.add("energy:intense");
            }
        }

        Set<String> immutable = Collections.unmodifiableSet(out);
        NORMALIZED_TAG_CACHE.put(song, immutable);
        return immutable;
    }

    public static double estimateBpm(@Nullable Song song) {
        if (song == null) return 0.0;
        if (song.isTimelineSong() && song.getTimelineData() != null) {
            return song.getTimelineData().nominalBpm();
        }
        // Legacy NBS tempo is ticks/sec; typical 4 ticks/beat -> tempo * 15 BPM
        float tps = song.getInitialTempo();
        if (tps <= 0.1f) return 120.0;
        double bpm = tps * 15.0;
        while (bpm > 210.0) bpm /= 2.0;
        while (bpm < 60.0) bpm *= 2.0;
        return bpm;
    }

    public static int energyRank(@Nullable Set<String> tags) {
        if (tags == null) return -1;
        if (tags.contains("energy:low")) return 0;
        if (tags.contains("energy:medium")) return 1;
        if (tags.contains("energy:high")) return 2;
        if (tags.contains("energy:intense")) return 3;
        return -1;
    }

    public static boolean matchesChip(@Nullable Song song, FilterChip chip) {
        if (song == null) return false;
        if (chip == null || chip == FilterChip.ALL) return true;
        if (chip == FilterChip.LYRICS) {
            return song.isTimelineSong()
                    && song.getTimelineData() != null
                    && song.getTimelineData().hasLyrics();
        }
        return matchesChip(song, extractNormalizedTags(song), chip);
    }

    public static boolean matchesChip(@Nullable Song song, @Nullable Set<String> tags, FilterChip chip) {
        if (song == null) return false;
        if (chip == null || chip == FilterChip.ALL) return true;
        if (chip == FilterChip.LYRICS) {
            return song.isTimelineSong()
                    && song.getTimelineData() != null
                    && song.getTimelineData().hasLyrics();
        }
        if (tags == null || tags.isEmpty()) return false;
        return switch (chip) {
            case CHILL -> tags.contains("mood:chill") || tags.contains("mood:cozy")
                    || tags.contains("mood:dreamy") || tags.contains("mood:focus")
                    || tags.contains("genre:ambient") || tags.contains("genre:lofi")
                    || tags.contains("energy:low");
            case ENERGETIC -> tags.contains("mood:energetic") || tags.contains("mood:party")
                    || tags.contains("mood:epic") || tags.contains("genre:dnb")
                    || tags.contains("genre:edm") || tags.contains("genre:eurobeat")
                    || tags.contains("energy:high") || tags.contains("energy:intense");
            case VOCALOID -> tags.contains("genre:vocaloid")
                    || tags.contains("vocal:teto") || tags.contains("vocal:miku");
            case GAME -> tags.contains("origin:game") || tags.contains("origin:minecraft")
                    || tags.contains("genre:chiptune");
            case ANIME -> tags.contains("origin:anime") || tags.contains("genre:jpop");
            case ROCK -> tags.contains("genre:rock") || tags.contains("genre:indie");
            case METAL -> tags.contains("genre:metal");
            case POP -> tags.contains("genre:pop") || tags.contains("genre:jpop");
            case ELECTRONIC -> tags.contains("genre:electronic") || tags.contains("genre:edm")
                    || tags.contains("genre:dnb") || tags.contains("genre:house")
                    || tags.contains("genre:synthwave") || tags.contains("genre:eurobeat")
                    || tags.contains("genre:chiptune");
            case CLASSICAL -> tags.contains("genre:classical") || tags.contains("genre:piano");
            case SOUNDTRACK -> tags.contains("genre:soundtrack") || tags.contains("origin:movie");
            case JAZZ -> tags.contains("genre:jazz") || tags.contains("genre:lofi");
            case HIPHOP -> tags.contains("genre:hiphop");
            case MELANCHOLIC -> tags.contains("mood:sad") || tags.contains("mood:melancholic")
                    || tags.contains("mood:nostalgic") || tags.contains("mood:dark");
            case EPIC -> tags.contains("mood:epic");
            case HAPPY -> tags.contains("mood:happy") || tags.contains("mood:playful")
                    || tags.contains("mood:romantic");
            default -> true;
        };
    }

    public static @Nullable String primaryDisplayTag(@Nullable Song song, Language lang) {
        if (song == null) return null;
        Set<String> tags = extractNormalizedTags(song);
        for (String prefix : List.of("genre:", "mood:", "origin:")) {
            for (String tag : tags) {
                if (tag.startsWith(prefix)) {
                    String val = tag.substring(prefix.length());
                    return formatTagLabel(val, lang);
                }
            }
        }
        return null;
    }

    private static String formatTagLabel(String val, Language lang) {
        return switch (val) {
            case "vocaloid" -> "Vocaloid";
            case "jpop" -> "J-Pop";
            case "dnb" -> "DnB";
            case "edm" -> "EDM";
            case "lofi" -> "Lo-Fi";
            case "minecraft" -> "Minecraft";
            case "game" -> lang == Language.EN ? "Game" : "Peli";
            case "chill" -> "Chill";
            case "energetic" -> lang == Language.EN ? "Energetic" : "Energia";
            case "soundtrack" -> "OST";
            default -> val.isEmpty() ? "" : Character.toUpperCase(val.charAt(0)) + val.substring(1);
        };
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
