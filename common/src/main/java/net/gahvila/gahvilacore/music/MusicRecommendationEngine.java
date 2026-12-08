package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.music.engine.model.Song;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Hybrid GMUS tag + listening-history recommendation engine powering the Home feed.
 * <p>
 * Combines explicit GMUS tags ({@code genre:*}, {@code mood:*}, {@code energy:*}, {@code lang:*},
 * {@code vocal:*}, {@code origin:*}) with artist/album affinity, BPM proximity, likes, and recent plays,
 * then applies discovery &amp; artist-diversity reranking.
 */
public final class MusicRecommendationEngine {

    public record TasteContext(
            Set<String> likedKeys,
            List<String> recentKeys,
            Map<String, Long> playCounts,
            @Nullable Song currentSong
    ) {
        public static TasteContext empty(@Nullable Song currentSong) {
            return new TasteContext(Set.of(), List.of(), Map.of(), currentSong);
        }
    }

    public record RankedChip(
            GmusTagTaxonomy.FilterChip chip,
            int matchCount,
            boolean personalized
    ) {}

    private static final Set<GmusTagTaxonomy.FilterChip> DEFAULT_COLD_START_CHIPS = Set.of(
            GmusTagTaxonomy.FilterChip.CHILL,
            GmusTagTaxonomy.FilterChip.ENERGETIC,
            GmusTagTaxonomy.FilterChip.VOCALOID,
            GmusTagTaxonomy.FilterChip.GAME,
            GmusTagTaxonomy.FilterChip.LYRICS
    );

    /**
     * Selects and orders personalized category filter chips that fit cleanly inside {@code maxPx}
     * using {@code gahvila:smallcaps} metrics:
     * <ul>
     *   <li>Always pins {@code ALL} first and guarantees {@code activeChip} stays visible.</li>
     *   <li>Filters out empty/dead categories (&lt; 2 songs in catalog).</li>
     *   <li>Ranks categories by the player's listening taste (likes, recent plays, play counts, current track)
     *       weighted by category specificity (IDF) so distinctive genres surface ahead of generic buckets.</li>
     *   <li>Deduplicates heavily overlapping categories (Jaccard &ge; 0.78) so every slot offers a distinct slice.</li>
     * </ul>
     */
    public static List<RankedChip> selectPersonalizedChips(
            List<Song> catalog,
            @Nullable TasteContext ctx,
            @Nullable GmusTagTaxonomy.FilterChip activeChip,
            Language lang,
            int maxPx,
            int sepPx
    ) {
        GmusTagTaxonomy.FilterChip active = activeChip != null ? activeChip : GmusTagTaxonomy.FilterChip.ALL;
        if (catalog == null || catalog.isEmpty()) {
            return List.of(new RankedChip(GmusTagTaxonomy.FilterChip.ALL, 0, false));
        }

        int n = catalog.size();
        Map<String, Integer> idxByKey = new HashMap<>(n * 2);
        List<Set<String>> allTags = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Song s = catalog.get(i);
            String k = canonicalSongKey(s);
            if (!k.isEmpty()) {
                idxByKey.putIfAbsent(k, i);
            }
            allTags.add(GmusTagTaxonomy.extractNormalizedTags(s));
        }

        // Per-song personal taste weight from likes, current song, recents, and play counts
        double[] songWeight = new double[n];
        double totalWeight = 0.0;
        if (ctx != null) {
            if (ctx.currentSong() != null) {
                Integer idx = idxByKey.get(canonicalSongKey(ctx.currentSong()));
                if (idx != null) {
                    songWeight[idx] += 2.0;
                    totalWeight += 2.0;
                }
            }
            if (ctx.likedKeys() != null) {
                for (String key : ctx.likedKeys()) {
                    Integer idx = idxByKey.get(key);
                    if (idx != null) {
                        songWeight[idx] += 3.2;
                        totalWeight += 3.2;
                    }
                }
            }
            if (ctx.recentKeys() != null) {
                for (int i = 0; i < ctx.recentKeys().size(); i++) {
                    Integer idx = idxByKey.get(ctx.recentKeys().get(i));
                    if (idx != null) {
                        double w = 2.2 * Math.pow(0.85, i);
                        songWeight[idx] += w;
                        totalWeight += w;
                    }
                }
            }
            if (ctx.playCounts() != null) {
                for (Map.Entry<String, Long> e : ctx.playCounts().entrySet()) {
                    long plays = e.getValue() != null ? e.getValue() : 0L;
                    if (plays <= 0) continue;
                    Integer idx = idxByKey.get(e.getKey());
                    if (idx != null) {
                        double w = 1.6 * Math.log1p(plays);
                        songWeight[idx] += w;
                        totalWeight += w;
                    }
                }
            }
        }

        record ScoredChip(
                GmusTagTaxonomy.FilterChip chip,
                int count,
                BitSet mask,
                double score,
                boolean personalized
        ) {}

        boolean hasHistory = totalWeight > 0.01;
        Map<GmusTagTaxonomy.FilterChip, ScoredChip> scoredMap = new EnumMap<>(GmusTagTaxonomy.FilterChip.class);
        List<ScoredChip> candidates = new ArrayList<>();

        for (GmusTagTaxonomy.FilterChip chip : GmusTagTaxonomy.FilterChip.values()) {
            if (chip == GmusTagTaxonomy.FilterChip.ALL) continue;
            BitSet mask = new BitSet(n);
            double matchedTasteWeight = 0.0;
            for (int i = 0; i < n; i++) {
                if (GmusTagTaxonomy.matchesChip(catalog.get(i), allTags.get(i), chip)) {
                    mask.set(i);
                    if (songWeight[i] > 0.0) {
                        matchedTasteWeight += songWeight[i];
                    }
                }
            }
            int count = mask.cardinality();
            if (count < 2 && chip != active) {
                continue;
            }

            // Specificity factor (IDF-like): rewards focused genres/moods over ultra-broad buckets
            double ratio = count / (double) n;
            double specificity = 0.50 + 0.50 * Math.min(1.6, Math.log(1.0 + 1.0 / Math.max(0.05, ratio)));
            double catalogPrior = Math.log1p(count) * 0.25 + (DEFAULT_COLD_START_CHIPS.contains(chip) ? 0.55 : 0.0);

            double score;
            boolean personalized = false;
            if (hasHistory) {
                double affinity = matchedTasteWeight / totalWeight; // 0..1+
                // Excess affinity above catalog baseline = genuine personal preference!
                double lift = Math.max(0.0, affinity - ratio * 0.55);
                personalized = affinity >= 0.14 && matchedTasteWeight >= 1.5;
                score = (affinity * 5.2 + lift * 4.0) * specificity + catalogPrior * 0.35;
                // Keep Lyrics slightly boosted if player listens to lyric tracks
                if (chip == GmusTagTaxonomy.FilterChip.LYRICS && affinity >= 0.20) {
                    score += 0.45;
                }
            } else {
                score = catalogPrior * specificity;
            }

            ScoredChip sc = new ScoredChip(chip, count, mask, score, personalized);
            scoredMap.put(chip, sc);
            candidates.add(sc);
        }

        candidates.sort(Comparator.comparingDouble(ScoredChip::score).reversed()
                .thenComparingInt(c -> c.chip().ordinal()));

        List<ScoredChip> picked = new ArrayList<>();
        int usedPx = SmallcapsFont.stringPx(GmusTagTaxonomy.FilterChip.ALL.label(lang), false);

        // Always reserve room for activeChip if non-ALL so clicking a chip never makes it disappear
        ScoredChip activeScored = active != GmusTagTaxonomy.FilterChip.ALL ? scoredMap.get(active) : null;
        int reservedActivePx = activeScored != null
                ? sepPx + SmallcapsFont.stringPx(active.label(lang), false)
                : 0;

        for (ScoredChip cand : candidates) {
            if (picked.size() >= 6) break;
            if (cand.chip() == active) {
                continue; // Added cleanly via reservation below
            }
            // Skip near-duplicate categories (e.g. Rock & Metal covering the exact same songs)
            boolean redundant = false;
            if (activeScored != null && jaccard(cand.mask(), activeScored.mask()) >= 0.78) {
                redundant = true;
            }
            for (ScoredChip existing : picked) {
                if (jaccard(cand.mask(), existing.mask()) >= 0.78) {
                    redundant = true;
                    break;
                }
            }
            if (redundant) continue;

            int chipPx = sepPx + SmallcapsFont.stringPx(cand.chip().label(lang), false);
            if (usedPx + reservedActivePx + chipPx <= maxPx) {
                picked.add(cand);
                usedPx += chipPx;
            }
        }

        if (activeScored != null && usedPx + reservedActivePx <= maxPx) {
            // Insert active chip in its natural affinity rank position
            int insertAt = 0;
            while (insertAt < picked.size() && picked.get(insertAt).score() >= activeScored.score()) {
                insertAt++;
            }
            picked.add(insertAt, activeScored);
        }

        List<RankedChip> result = new ArrayList<>(picked.size() + 1);
        result.add(new RankedChip(GmusTagTaxonomy.FilterChip.ALL, n, false));
        for (ScoredChip sc : picked) {
            result.add(new RankedChip(sc.chip(), sc.count(), sc.personalized()));
        }
        return result;
    }

    private static double jaccard(BitSet a, BitSet b) {
        int aCard = a.cardinality();
        int bCard = b.cardinality();
        if (aCard == 0 && bCard == 0) return 1.0;
        BitSet inter = (BitSet) a.clone();
        inter.and(b);
        int interCard = inter.cardinality();
        int unionCard = aCard + bCard - interCard;
        return unionCard > 0 ? (interCard / (double) unionCard) : 0.0;
    }

    private MusicRecommendationEngine() {
    }

    /**
     * Canonical normalized song key matching {@code VelocityMusicStatsManager.canonicalSongKey}.
     */
    public static String canonicalSongKey(@Nullable Song song) {
        if (song == null || song.getMetadata() == null || song.getMetadata().getTitle() == null) {
            return "";
        }
        return song.getMetadata().getTitle().trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Returns up to {@code limit} personalized song recommendations from {@code catalog},
     * optionally filtered by {@code chip}.
     */
    public static List<Song> recommend(
            List<Song> catalog,
            TasteContext ctx,
            GmusTagTaxonomy.FilterChip chip,
            int limit,
            long varietySeed
    ) {
        if (catalog == null || catalog.isEmpty() || limit <= 0) {
            return List.of();
        }

        // Index catalog by canonical key & precompute tags + document frequency for IDF weighting
        Map<String, Song> byKey = new HashMap<>(catalog.size() * 2);
        Map<Song, Set<String>> songTags = new HashMap<>(catalog.size() * 2);
        Map<String, Integer> tagDocFreq = new HashMap<>();

        for (Song song : catalog) {
            String key = canonicalSongKey(song);
            if (!key.isEmpty()) {
                byKey.putIfAbsent(key, song);
            }
            Set<String> tags = GmusTagTaxonomy.extractNormalizedTags(song);
            songTags.put(song, tags);
            for (String tag : tags) {
                tagDocFreq.merge(tag, 1, Integer::sum);
            }
        }

        // Build weighted taste profile from likes, current track, recents, and play counts
        Map<String, Double> tagProfile = new HashMap<>();
        Map<String, Double> artistProfile = new HashMap<>();
        Map<String, Double> albumProfile = new HashMap<>();
        double bpmWeightedSum = 0.0;
        double bpmWeightTotal = 0.0;
        double lyricsAffinity = 0.0;
        double totalSeedWeight = 0.0;

        Set<String> excludedImmediate = new HashSet<>();
        if (ctx != null) {
            if (ctx.currentSong() != null) {
                String curKey = canonicalSongKey(ctx.currentSong());
                excludedImmediate.add(curKey);
                double w = 2.2;
                accumulateSeed(ctx.currentSong(), w, songTags, tagProfile, artistProfile, albumProfile);
                bpmWeightedSum += GmusTagTaxonomy.estimateBpm(ctx.currentSong()) * w;
                bpmWeightTotal += w;
                if (hasLyrics(ctx.currentSong())) lyricsAffinity += w;
                totalSeedWeight += w;
            }
            if (ctx.likedKeys() != null) {
                for (String key : ctx.likedKeys()) {
                    Song s = byKey.get(key);
                    if (s == null) continue;
                    double w = 3.0;
                    accumulateSeed(s, w, songTags, tagProfile, artistProfile, albumProfile);
                    bpmWeightedSum += GmusTagTaxonomy.estimateBpm(s) * w;
                    bpmWeightTotal += w;
                    if (hasLyrics(s)) lyricsAffinity += w;
                    totalSeedWeight += w;
                }
            }
            if (ctx.recentKeys() != null) {
                for (int i = 0; i < ctx.recentKeys().size(); i++) {
                    String key = ctx.recentKeys().get(i);
                    if (i < 3) {
                        excludedImmediate.add(key);
                    }
                    Song s = byKey.get(key);
                    if (s == null) continue;
                    double w = 2.0 * Math.pow(0.84, i);
                    accumulateSeed(s, w, songTags, tagProfile, artistProfile, albumProfile);
                    bpmWeightedSum += GmusTagTaxonomy.estimateBpm(s) * w;
                    bpmWeightTotal += w;
                    if (hasLyrics(s)) lyricsAffinity += w;
                    totalSeedWeight += w;
                }
            }
            if (ctx.playCounts() != null) {
                for (Map.Entry<String, Long> e : ctx.playCounts().entrySet()) {
                    long plays = e.getValue() != null ? e.getValue() : 0L;
                    if (plays <= 0) continue;
                    Song s = byKey.get(e.getKey());
                    if (s == null) continue;
                    double w = Math.log1p(plays) * 1.5;
                    accumulateSeed(s, w, songTags, tagProfile, artistProfile, albumProfile);
                    bpmWeightedSum += GmusTagTaxonomy.estimateBpm(s) * w;
                    bpmWeightTotal += w;
                    if (hasLyrics(s)) lyricsAffinity += w;
                    totalSeedWeight += w;
                }
            }
        }

        double preferredBpm = bpmWeightTotal > 0.01 ? (bpmWeightedSum / bpmWeightTotal) : 120.0;
        double lyricsRatio = totalSeedWeight > 0.01 ? (lyricsAffinity / totalSeedWeight) : 0.3;
        double nDocs = Math.max(2.0, catalog.size());

        record ScoredSong(Song song, double score, String primaryArtist) {}
        List<ScoredSong> scored = new ArrayList<>();

        for (Song candidate : catalog) {
            if (!GmusTagTaxonomy.matchesChip(candidate, chip)) {
                continue;
            }
            String key = canonicalSongKey(candidate);
            if (excludedImmediate.contains(key)) {
                continue;
            }

            double score = 0.0;
            Set<String> cTags = songTags.getOrDefault(candidate, Set.of());

            if (totalSeedWeight > 0.01) {
                // 1. Tag affinity (IDF-weighted by category)
                for (String tag : cTags) {
                    Double profW = tagProfile.get(tag);
                    if (profW != null && profW > 0.0) {
                        int df = tagDocFreq.getOrDefault(tag, 1);
                        double idf = Math.log(1.0 + nDocs / (1.0 + df));
                        double catWeight = GmusTagTaxonomy.categoryOf(tag).baseWeight();
                        score += Math.min(3.5, profW / totalSeedWeight * 4.5) * catWeight * (0.45 + 0.55 * idf);
                    }
                }

                // 2. Artist token affinity
                for (String token : extractArtistTokens(candidate)) {
                    Double aw = artistProfile.get(token);
                    if (aw != null && aw > 0.0) {
                        score += Math.min(3.0, aw / totalSeedWeight * 5.0) * 3.5;
                    }
                }

                // 3. Album affinity
                String album = normalizedAlbum(candidate);
                if (!album.isEmpty()) {
                    Double alw = albumProfile.get(album);
                    if (alw != null && alw > 0.0) {
                        score += Math.min(2.0, alw / totalSeedWeight * 4.0) * 1.8;
                    }
                }

                // 4. BPM proximity
                double bpm = GmusTagTaxonomy.estimateBpm(candidate);
                if (bpm > 0 && preferredBpm > 0) {
                    double diff = bpm - preferredBpm;
                    score += 1.2 * Math.exp(-(diff * diff) / (2.0 * 24.0 * 24.0));
                }

                // 5. Discovery boost: gently reward songs the player hasn't overplayed yet
                long plays = (ctx != null && ctx.playCounts() != null)
                        ? ctx.playCounts().getOrDefault(key, 0L)
                        : 0L;
                if (plays == 0) {
                    score += 1.4; // Fresh discovery nudge!
                } else {
                    score -= Math.min(2.5, Math.log1p(plays) * 0.65);
                }
            } else {
                // Cold-start user: highlight rich .gmus tracks with lyrics & variety
                if (candidate.isTimelineSong()) score += 1.5;
                if (hasLyrics(candidate)) score += 1.0;
                if (!cTags.isEmpty()) score += 0.8;
            }

            if (hasLyrics(candidate) && lyricsRatio >= 0.25) {
                score += 0.5;
            }

            // Deterministic gentle jitter so refresh (varietySeed) rotates fresh picks cleanly
            double jitter = deterministicUnitHash(key, varietySeed) * (totalSeedWeight > 0.01 ? 1.15 : 2.8);
            score += jitter;

            scored.add(new ScoredSong(candidate, score, primaryArtist(candidate)));
        }

        scored.sort(Comparator.comparingDouble(ScoredSong::score).reversed());

        // Diversity pass: avoid flooding recommendations with >2 songs from the exact same artist
        List<Song> picked = new ArrayList<>(limit);
        Map<String, Integer> artistCount = new HashMap<>();
        List<Song> overflow = new ArrayList<>();

        for (ScoredSong ss : scored) {
            if (picked.size() >= limit) break;
            String artist = ss.primaryArtist();
            int seen = artist.isEmpty() ? 0 : artistCount.getOrDefault(artist, 0);
            if (!artist.isEmpty() && seen >= 2) {
                overflow.add(ss.song());
                continue;
            }
            picked.add(ss.song());
            if (!artist.isEmpty()) {
                artistCount.put(artist, seen + 1);
            }
        }
        for (Song extra : overflow) {
            if (picked.size() >= limit) break;
            picked.add(extra);
        }
        return picked;
    }

    private static void accumulateSeed(
            Song song,
            double weight,
            Map<Song, Set<String>> songTags,
            Map<String, Double> tagProfile,
            Map<String, Double> artistProfile,
            Map<String, Double> albumProfile
    ) {
        Set<String> tags = songTags.getOrDefault(song, GmusTagTaxonomy.extractNormalizedTags(song));
        for (String tag : tags) {
            tagProfile.merge(tag, weight, Double::sum);
        }
        // Also softly credit adjacent energy tiers
        int eRank = GmusTagTaxonomy.energyRank(tags);
        if (eRank >= 0) {
            String[] energyTags = {"energy:low", "energy:medium", "energy:high", "energy:intense"};
            if (eRank > 0) tagProfile.merge(energyTags[eRank - 1], weight * 0.35, Double::sum);
            if (eRank + 1 < energyTags.length) tagProfile.merge(energyTags[eRank + 1], weight * 0.35, Double::sum);
        }
        for (String token : extractArtistTokens(song)) {
            artistProfile.merge(token, weight, Double::sum);
        }
        String album = normalizedAlbum(song);
        if (!album.isEmpty()) {
            albumProfile.merge(album, weight, Double::sum);
        }
    }

    public static Set<String> extractArtistTokens(@Nullable Song song) {
        if (song == null || song.getMetadata() == null) return Set.of();
        String raw = song.getMetadata().getOriginalAuthor();
        if (raw == null || raw.isBlank()) {
            raw = song.getMetadata().getAuthor();
        }
        if (raw == null || raw.isBlank()) return Set.of();
        String lower = raw.toLowerCase(Locale.ROOT);
        String[] parts = lower.split("[,&/]|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bx\\b");
        Set<String> tokens = new LinkedHashSet<>();
        for (String p : parts) {
            String trimmed = p.trim();
            if (trimmed.length() >= 2 && !trimmed.equals("unknown") && !trimmed.equals("gahvila")) {
                tokens.add(trimmed);
            }
        }
        return tokens;
    }

    private static String primaryArtist(Song song) {
        Set<String> tokens = extractArtistTokens(song);
        return tokens.isEmpty() ? "" : tokens.iterator().next();
    }

    private static String normalizedAlbum(Song song) {
        if (song == null || song.getMetadata() == null || song.getMetadata().getAlbum() == null) return "";
        return song.getMetadata().getAlbum().trim().toLowerCase(Locale.ROOT);
    }

    private static boolean hasLyrics(Song song) {
        return song != null
                && song.isTimelineSong()
                && song.getTimelineData() != null
                && song.getTimelineData().hasLyrics();
    }

    private static double deterministicUnitHash(String key, long seed) {
        long h = seed * 0x9E3779B97F4A7C15L;
        for (int i = 0; i < key.length(); i++) {
            h = (h ^ key.charAt(i)) * 0xBF58476D1CE4E5B9L;
        }
        h ^= (h >>> 30);
        h *= 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 27);
        return ((h >>> 11) & 0x1FFFFFL) / (double) 0x200000L;
    }
}
