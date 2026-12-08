package net.gahvila.gahvilacore.music.teto;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rule-based Finnish Grapheme-to-Phoneme (G2P) and prosody scheduler for Kasane Teto
 * concatenated speech units in Minecraft (assets/minecraft/sounds/teto/*.ogg).
 * Uses measured per-clip timing metadata from {@code /teto_timings.json} so crossfades,
 * VC transitions, and long/diphthong nuclei align tightly without polyphonic bleed.
 */
public final class FinnishPhonemizer {

    public record SpeechFrame(String soundEvent, long delayAfterMs, float pitch, float volume) {}

    /**
     * Musical singing note specifying a Finnish lyric syllable, MIDI note number (C#4 = 61), and duration in milliseconds.
     */
    public record SingNote(String syllable, int midiNote, long durationMs) {}

    private static final int TETO_BASE_MIDI = 61; // C#4 (277.18 Hz)

    private record UnitTiming(double preMs, double totalMs, double fadeOutMs, double advanceMs) {}

    private static final String PREFIX = "minecraft:teto.";
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[\\p{L}\\p{N}]+|[.,!?;:\\-]");
    private static final Pattern TIMING_ENTRY_PATTERN = Pattern.compile(
            "\"([a-z0-9_]+)\":\\{\"advanceMs\":([0-9.]+),\"fadeOutMs\":([0-9.]+),\"preMs\":([0-9.]+),\"totalMs\":([0-9.]+)}"
    );

    private static final Set<String> DIPHTHONGS = Set.of(
            "ai", "ei", "oi", "ui", "yi", "äi", "öi",
            "au", "eu", "iu", "ou",
            "ey", "äy", "öy",
            "ie", "uo", "yö"
    );

    private static final Set<Character> FINNISH_VOWELS = Set.of('a', 'e', 'i', 'o', 'u', 'y', 'ä', 'ö');
    private static final Set<String> STOP_CONSONANTS = Set.of("k", "t", "p");
    private static final Set<String> STOP_CODAS = Set.of("b", "d", "g", "k", "p", "t");
    private static final Set<String> UNVOICED_CONSONANTS = Set.of("h", "k", "t", "p", "s", "sh", "f");
    private static final Set<String> SUPPORTED_CONSONANTS = Set.of(
            "b", "d", "f", "g", "h", "j", "k", "l", "m", "n", "p", "r", "s", "t", "v", "sh"
    );
    private static final Set<String> SUPPORTED_CODAS = Set.of(
            "b", "d", "f", "g", "h", "k", "l", "m", "n", "ng", "p", "r", "s", "t", "v", "sh"
    );

    private static final Map<String, UnitTiming> UNIT_TIMINGS = loadTimings();

    private FinnishPhonemizer() {}

    private static Map<String, UnitTiming> loadTimings() {
        try (InputStream in = FinnishPhonemizer.class.getResourceAsStream("/teto_timings.json")) {
            if (in == null) {
                return Map.of();
            }
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Map<String, UnitTiming> map = new HashMap<>();
            Matcher m = TIMING_ENTRY_PATTERN.matcher(json);
            while (m.find()) {
                String unit = m.group(1);
                double adv = Double.parseDouble(m.group(2));
                double fadeOut = Double.parseDouble(m.group(3));
                double pre = Double.parseDouble(m.group(4));
                double total = Double.parseDouble(m.group(5));
                map.put(unit, new UnitTiming(pre, total, fadeOut, adv));
            }
            return Collections.unmodifiableMap(map);
        } catch (IOException e) {
            return Map.of();
        }
    }

    /**
     * Converts Finnish text into an ordered sequence of timed voicebank sound frames.
     */
    public static List<SpeechFrame> compile(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return List.of();
        }

        // Split into raw tokens (words + punctuation)
        List<String> rawTokens = new ArrayList<>();
        Matcher matcher = TOKEN_PATTERN.matcher(rawText.trim());
        while (matcher.find()) {
            String tok = matcher.group();
            if (isAllDigits(tok)) {
                expandFinnishNumber(tok, rawTokens);
            } else {
                rawTokens.add(tok);
            }
        }

        // Group into sentences delimited by sentence-ending punctuation
        List<SpeechFrame> frames = new ArrayList<>();
        List<String> sentenceTokens = new ArrayList<>();
        for (int i = 0; i < rawTokens.size(); i++) {
            String tok = rawTokens.get(i);
            sentenceTokens.add(tok);
            boolean isEnd = tok.equals(".") || tok.equals("!") || tok.equals("?");
            if (isEnd || i == rawTokens.size() - 1) {
                char endPunct = isEnd ? tok.charAt(0) : '.';
                compileSentence(sentenceTokens, endPunct, frames);
                sentenceTokens.clear();
            }
        }
        return frames;
    }

    /**
     * Estimates total playback duration in milliseconds for the given Finnish text at normal speed ({@code 1.0f}).
     */
    public static long estimateDurationMs(String rawText) {
        return estimateDurationMs(compile(rawText), 1.0f);
    }

    /**
     * Estimates total playback duration in milliseconds for the given Finnish text at a given speed multiplier.
     */
    public static long estimateDurationMs(String rawText, float speed) {
        return estimateDurationMs(compile(rawText), speed);
    }

    /**
     * Estimates total playback duration in milliseconds for a compiled frame sequence at normal speed.
     */
    public static long estimateDurationMs(List<SpeechFrame> frames) {
        return estimateDurationMs(frames, 1.0f);
    }

    /**
     * Estimates total playback duration in milliseconds for a compiled frame sequence at a given speed multiplier.
     */
    public static long estimateDurationMs(List<SpeechFrame> frames, float speed) {
        if (frames == null || frames.isEmpty()) {
            return 0L;
        }
        float safeSpeed = Math.max(0.25f, Math.min(3.0f, speed));
        long total = 0L;
        for (SpeechFrame frame : frames) {
            total += Math.round(Math.max(0L, frame.delayAfterMs()) / (double) safeSpeed);
        }
        return total;
    }

    private static void compileSentence(List<String> tokens, char endPunct, List<SpeechFrame> out) {
        List<Integer> wordIndices = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            if (!isPunctuation(tokens.get(i))) {
                wordIndices.add(i);
            }
        }
        if (wordIndices.isEmpty()) {
            return;
        }

        int lastWordIdx = wordIndices.get(wordIndices.size() - 1);
        float basePitch = endPunct == '!' ? 1.025f : 1.00f;

        for (int i = 0; i < tokens.size(); i++) {
            String tok = tokens.get(i);
            if (isPunctuation(tok)) {
                long pauseMs = switch (tok) {
                    case ",", ";", ":", "-" -> 150L;
                    case ".", "!", "?" -> 260L;
                    default -> 110L;
                };
                if (!out.isEmpty()) {
                    SpeechFrame last = out.remove(out.size() - 1);
                    out.add(new SpeechFrame(last.soundEvent(), last.delayAfterMs() + pauseMs, last.pitch(), last.volume()));
                }
                continue;
            }

            boolean isFinalWord = (i == lastWordIdx);
            float wordPitchMult = basePitch;
            if (isFinalWord) {
                if (endPunct == '?') {
                    wordPitchMult *= 1.045f;
                } else if (endPunct == '.') {
                    wordPitchMult *= 0.97f;
                }
            }

            int wordStartIdx = out.size();
            compileWord(tok, wordPitchMult, isFinalWord && endPunct == '?', out);
            protectWordInternalStopOnsets(out, wordStartIdx);

            if (!out.isEmpty()) {
                SpeechFrame last = out.remove(out.size() - 1);
                out.add(new SpeechFrame(last.soundEvent(), last.delayAfterMs() + 30L, last.pitch(), last.volume()));
            }
        }
    }

    /**
     * Compiles a melody of sung Finnish syllables using exact MIDI pitch scaling (octave-folded into C#3..C#5)
     * and extended {@code teto.sing_hold_*} vowel sustains for long held notes.
     */
    public static List<SpeechFrame> compileSong(List<SingNote> notes) {
        if (notes == null || notes.isEmpty()) {
            return List.of();
        }
        List<SpeechFrame> out = new ArrayList<>();
        for (SingNote note : notes) {
            if (note == null || note.durationMs() <= 0L) {
                continue;
            }
            if (note.syllable() == null || note.syllable().isBlank()) {
                out.add(new SpeechFrame(null, note.durationMs(), 1.0f, 0.0f));
                continue;
            }
            float pitch = midiToPitch(note.midiNote());
            List<SpeechFrame> sylFrames = new ArrayList<>();
            compileWord(note.syllable().trim(), pitch, false, false, sylFrames);
            protectWordInternalStopOnsets(sylFrames, 0);

            if (sylFrames.isEmpty()) {
                out.add(new SpeechFrame(null, note.durationMs(), pitch, 0.0f));
                continue;
            }

            long naturalMs = estimateDurationMs(sylFrames);
            long targetMs = Math.max(40L, note.durationMs());
            String holdKey = findLastVowelKey(note.syllable());

            if (targetMs <= naturalMs + 40L || holdKey == null) {
                long beforeLastMs = naturalMs - sylFrames.get(sylFrames.size() - 1).delayAfterMs();
                SpeechFrame last = sylFrames.get(sylFrames.size() - 1);
                long adjustedLast = Math.max(30L, targetMs - beforeLastMs);
                sylFrames.set(sylFrames.size() - 1, new SpeechFrame(last.soundEvent(), adjustedLast, last.pitch(), last.volume()));
                out.addAll(sylFrames);
            } else {
                // Keep onset/body, crossfade smoothly into held steady sing_hold_<v> frames
                int vowelIdx = findLastVoicedVowelFrameIndex(sylFrames);
                if (vowelIdx >= 0) {
                    SpeechFrame vf = sylFrames.get(vowelIdx);
                    long trimmed = Math.max(45L, vf.delayAfterMs() - 35L);
                    sylFrames.set(vowelIdx, new SpeechFrame(vf.soundEvent(), trimmed, vf.pitch(), vf.volume()));
                }
                long elapsed = 0L;
                for (int idx = 0; idx <= (vowelIdx >= 0 ? vowelIdx : sylFrames.size() - 1); idx++) {
                    SpeechFrame f = sylFrames.get(idx);
                    out.add(f);
                    elapsed += f.delayAfterMs();
                }

                long codaReserveMs = 0L;
                List<SpeechFrame> trailingCodas = new ArrayList<>();
                if (vowelIdx >= 0 && vowelIdx + 1 < sylFrames.size()) {
                    for (int idx = vowelIdx + 1; idx < sylFrames.size(); idx++) {
                        SpeechFrame cf = sylFrames.get(idx);
                        trailingCodas.add(cf);
                        codaReserveMs += cf.delayAfterMs();
                    }
                }

                long holdNeeded = Math.max(40L, targetMs - elapsed - codaReserveMs);
                String holdEvent = PREFIX + "sing_hold_" + holdKey;
                long maxSingleHold = Math.max(400L, unitAdvanceMs("sing_hold_" + holdKey, 865L) - 40L);
                while (holdNeeded > maxSingleHold) {
                    out.add(new SpeechFrame(holdEvent, maxSingleHold, pitch, 0.96f));
                    holdNeeded -= maxSingleHold;
                }
                out.add(new SpeechFrame(holdEvent, holdNeeded, pitch, 0.96f));
                out.addAll(trailingCodas);
            }
        }
        return out;
    }

    /**
     * Converts a MIDI note number to a clamped OpenAL pitch relative to Teto's native C#4 (MIDI 61),
     * octave-folding notes outside C#3..C#5 so harmonies remain in tune.
     */
    public static float midiToPitch(int midiNote) {
        int folded = midiNote;
        while (folded < TETO_BASE_MIDI - 12) folded += 12;
        while (folded > TETO_BASE_MIDI + 12) folded -= 12;
        return clampPitch((float) Math.pow(2.0, (folded - TETO_BASE_MIDI) / 12.0));
    }

    private static String findLastVowelKey(String syllable) {
        List<String> units = normalizeToPhonemeChars(syllable);
        for (int i = units.size() - 1; i >= 0; i--) {
            if (isVowelUnit(units.get(i))) {
                return mapVowel(units.get(i).charAt(0));
            }
        }
        return null;
    }

    private static int findLastVoicedVowelFrameIndex(List<SpeechFrame> frames) {
        for (int i = frames.size() - 1; i >= 0; i--) {
            String ev = frames.get(i).soundEvent();
            if (ev != null && (ev.startsWith(PREFIX + "cv_") || ev.startsWith(PREFIX + "vowel_") || ev.startsWith(PREFIX + "diph_"))) {
                return i;
            }
        }
        return -1;
    }

    private static void compileWord(String word, float wordPitchMult, boolean risingQuestion, List<SpeechFrame> out) {
        compileWord(word, wordPitchMult, true, risingQuestion, out);
    }

    private static void compileWord(String word, float wordPitchMult, boolean applyDeclination, boolean risingQuestion, List<SpeechFrame> out) {
        List<String> units = normalizeToPhonemeChars(word);
        if (units.isEmpty()) {
            return;
        }

        int i = 0;
        int syllableIndex = 0;

        while (i < units.size()) {
            float sylMult = 1.0f;
            if (applyDeclination) {
                // Gentle Finnish declination: keep step sizes subtle (~1.5%) to avoid pitch-shift beating
                sylMult = syllableIndex == 0 ? 1.025f : Math.max(0.965f, 1.005f - syllableIndex * 0.015f);
                if (risingQuestion && i >= units.size() - 2) {
                    sylMult *= 1.035f;
                }
            }
            float pitch = clampPitch(wordPitchMult * sylMult);

            String cur = units.get(i);
            if (isVowelUnit(cur)) {
                char v1 = cur.charAt(0);
                boolean hasV2 = (i + 1 < units.size()) && isVowelUnit(units.get(i + 1));
                if (hasV2) {
                    char v2 = units.get(i + 1).charAt(0);
                    if (v1 == v2) {
                        String uName = "vowel_long_" + mapVowel(v1);
                        out.add(new SpeechFrame(PREFIX + uName, unitAdvanceMs(uName, 207L), pitch, 1.0f));
                        i = tryAttachClosingCoda(units, i + 2, pitch, out);
                        syllableIndex++;
                        continue;
                    } else if (DIPHTHONGS.contains("" + v1 + v2)) {
                        String uName = "diph_" + mapVowel(v1) + "_" + mapVowel(v2);
                        out.add(new SpeechFrame(PREFIX + uName, unitAdvanceMs(uName, 158L), pitch, 1.0f));
                        i = tryAttachClosingCoda(units, i + 2, pitch, out);
                        syllableIndex++;
                        continue;
                    }
                }
                String uName = "vowel_" + mapVowel(v1);
                out.add(new SpeechFrame(PREFIX + uName, unitAdvanceMs(uName, 100L), pitch, 1.0f));
                i = tryAttachClosingCoda(units, i + 1, pitch, out);
                syllableIndex++;
                continue;
            }

            // Consonant token
            if ("ng".equals(cur)) {
                out.add(new SpeechFrame(PREFIX + "coda_ng", unitAdvanceMs("coda_ng", 90L), pitch, 0.90f));
                i++;
                continue;
            }

            // Standalone geminate continuant at start/post-coda (rare)
            if (i + 1 < units.size() && cur.equals(units.get(i + 1)) && (i + 2 < units.size()) && isVowelUnit(units.get(i + 2))) {
                if (STOP_CONSONANTS.contains(cur)) {
                    out.add(new SpeechFrame(null, 34L, pitch, 0.0f));
                } else if (SUPPORTED_CODAS.contains(cur)) {
                    float cPitch = UNVOICED_CONSONANTS.contains(cur) ? 1.0f : pitch;
                    out.add(new SpeechFrame(PREFIX + "coda_" + cur, 36L, cPitch, 0.90f));
                }
                i++;
                continue;
            }

            // CV syllable: Consonant + Vowel(+Vowel)
            if (i + 1 < units.size() && isVowelUnit(units.get(i + 1)) && SUPPORTED_CONSONANTS.contains(cur)) {
                char v1 = units.get(i + 1).charAt(0);
                boolean hasV2 = (i + 2 < units.size()) && isVowelUnit(units.get(i + 2));

                if (hasV2) {
                    char v2 = units.get(i + 2).charAt(0);
                    if (v1 == v2) {
                        String uName = "cv_long_" + cur + "_" + mapVowel(v1);
                        out.add(new SpeechFrame(PREFIX + uName, unitAdvanceMs(uName, 210L), pitch, 1.0f));
                        i = tryAttachClosingCoda(units, i + 3, pitch, out);
                        syllableIndex++;
                        continue;
                    } else if (DIPHTHONGS.contains("" + v1 + v2)) {
                        String cvName = "cv_" + cur + "_" + mapVowel(v1);
                        String vName = "vowel_" + mapVowel(v2);
                        long cvDelay = Math.max(40L, unitAdvanceMs(cvName, 110L) - 6L);
                        out.add(new SpeechFrame(PREFIX + cvName, cvDelay, pitch, 1.0f));
                        out.add(new SpeechFrame(PREFIX + vName, unitAdvanceMs(vName, 100L), pitch, 0.98f));
                        i = tryAttachClosingCoda(units, i + 3, pitch, out);
                        syllableIndex++;
                        continue;
                    }
                }

                String cvName = "cv_" + cur + "_" + mapVowel(v1);
                out.add(new SpeechFrame(PREFIX + cvName, unitAdvanceMs(cvName, 115L), pitch, 1.0f));
                i = tryAttachClosingCoda(units, i + 2, pitch, out);
                syllableIndex++;
                continue;
            }

            // Cluster / fallback standalone coda consonant (not immediately preceded by a vowel or followed by a vowel)
            if (SUPPORTED_CODAS.contains(cur)) {
                if (STOP_CODAS.contains(cur)) {
                    out.add(new SpeechFrame(null, 24L, pitch, 0.0f));
                }
                String codaName = "coda_" + cur;
                float codaPitch = UNVOICED_CONSONANTS.contains(cur) ? 1.0f : pitch;
                out.add(new SpeechFrame(PREFIX + codaName, unitAdvanceMs(codaName, 44L), codaPitch, 0.90f));
            }
            i++;
        }
    }

    /**
     * Prevents word-internal stop CV bursts (k/t/p/b/d/g) from being masked by the 18ms overlap tail
     * of the immediately preceding voiced syllable or coda.
     */
    private static void protectWordInternalStopOnsets(List<SpeechFrame> frames, int wordStartIdx) {
        for (int j = wordStartIdx; j < frames.size() - 1; j++) {
            SpeechFrame cur = frames.get(j);
            SpeechFrame nxt = frames.get(j + 1);
            if (cur.soundEvent() != null && isStopCvEvent(nxt.soundEvent())) {
                frames.set(j, new SpeechFrame(cur.soundEvent(), cur.delayAfterMs() + 12L, cur.pitch(), cur.volume()));
            }
        }
    }

    private static boolean isStopCvEvent(String soundEvent) {
        if (soundEvent == null || !soundEvent.startsWith(PREFIX)) {
            return false;
        }
        String u = soundEvent.substring(PREFIX.length());
        String rest = u.startsWith("cv_long_") ? u.substring("cv_long_".length())
                : (u.startsWith("cv_") ? u.substring("cv_".length()) : null);
        if (rest == null) {
            return false;
        }
        int sep = rest.indexOf('_');
        return sep > 0 && STOP_CODAS.contains(rest.substring(0, sep));
    }

    /**
     * Attaches a dry coda consonant (with brief pre-burst silent oral closure for stops)
     * immediately after a vowel nucleus when {@code codaIdx} closes that syllable.
     *
     * @return next unit index to resume parsing from
     */
    private static int tryAttachClosingCoda(List<String> units, int codaIdx, float vowelPitch, List<SpeechFrame> out) {
        if (!isCodaContext(units, codaIdx)) {
            return codaIdx;
        }
        String coda = units.get(codaIdx);

        // Geminate stop (kk, tt, pp + V): insert silent oral closure instead of double-bursting
        boolean isGeminate = (codaIdx + 1 < units.size())
                && coda.equals(units.get(codaIdx + 1))
                && (codaIdx + 2 < units.size())
                && isVowelUnit(units.get(codaIdx + 2));
        if (isGeminate && STOP_CONSONANTS.contains(coda)) {
            out.add(new SpeechFrame(null, 34L, vowelPitch, 0.0f));
            return codaIdx + 1;
        }

        if (STOP_CODAS.contains(coda)) {
            out.add(new SpeechFrame(null, 24L, vowelPitch, 0.0f));
            String codaName = "coda_" + coda;
            out.add(new SpeechFrame(PREFIX + codaName, unitAdvanceMs(codaName, 36L), 1.0f, 0.90f));
            return codaIdx + 1;
        }

        if (SUPPORTED_CODAS.contains(coda)) {
            String codaName = "coda_" + coda;
            long delayMs = isGeminate ? 36L : unitAdvanceMs(codaName, 44L);
            float codaPitch = UNVOICED_CONSONANTS.contains(coda) ? 1.0f : vowelPitch;
            out.add(new SpeechFrame(PREFIX + codaName, delayMs, codaPitch, 0.90f));
            return codaIdx + 1;
        }

        return codaIdx;
    }

    private static boolean isCodaContext(List<String> units, int idx) {
        if (idx >= units.size()) {
            return false;
        }
        String c = units.get(idx);
        if (isVowelUnit(c)) {
            return false;
        }
        // Finnish orthography 'ng' is always a coda/geminate velar nasal [ŋŋ]
        if ("ng".equals(c)) {
            return true;
        }
        if (idx + 1 >= units.size()) {
            return true;
        }
        // Consonant followed by another consonant (either geminate C+C+V or cluster C1+C2) closes the preceding syllable
        return !isVowelUnit(units.get(idx + 1));
    }

    private static long unitAdvanceMs(String unitName, long fallbackMs) {
        UnitTiming tm = UNIT_TIMINGS.get(unitName);
        if (tm == null) {
            return fallbackMs;
        }
        return Math.max(25L, Math.round(tm.advanceMs()));
    }

    private static List<String> normalizeToPhonemeChars(String rawWord) {
        String w = rawWord.toLowerCase(Locale.ROOT)
                .replace("å", "o")
                .replace("š", "sh")
                .replace("ž", "s")
                .replace("w", "v")
                .replace("x", "ks")
                .replace("z", "ts")
                .replace("q", "k");

        // Resolve 'c' contextually: before front vowels -> 's', else 'k'
        StringBuilder sb = new StringBuilder(w.length());
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            if (ch == 'c') {
                char next = (i + 1 < w.length()) ? w.charAt(i + 1) : '\0';
                sb.append((next == 'e' || next == 'i' || next == 'y' || next == 'ä' || next == 'ö') ? 's' : 'k');
            } else {
                sb.append(ch);
            }
        }
        w = sb.toString();

        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            if (i + 1 < w.length()) {
                char next = w.charAt(i + 1);
                if (ch == 's' && next == 'h') {
                    tokens.add("sh");
                    i++;
                    continue;
                }
                if (ch == 'n' && next == 'g') {
                    tokens.add("ng");
                    i++;
                    continue;
                }
                if (ch == 'n' && next == 'k') {
                    tokens.add("ng");
                    tokens.add("k");
                    i++;
                    continue;
                }
            }
            if (FINNISH_VOWELS.contains(ch) || SUPPORTED_CONSONANTS.contains(String.valueOf(ch))) {
                tokens.add(String.valueOf(ch));
            }
        }
        return tokens;
    }

    private static boolean isVowelUnit(String tok) {
        return tok.length() == 1 && FINNISH_VOWELS.contains(tok.charAt(0));
    }

    private static String mapVowel(char v) {
        return switch (v) {
            case 'ä' -> "ae";
            case 'ö' -> "oe";
            default -> String.valueOf(v);
        };
    }

    public static float clampPitch(float pitch) {
        return Math.max(0.5f, Math.min(2.0f, pitch));
    }

    private static boolean isPunctuation(String s) {
        return s.length() == 1 && !Character.isLetterOrDigit(s.charAt(0));
    }

    private static boolean isAllDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return !s.isEmpty();
    }

    private static void expandFinnishNumber(String digits, List<String> out) {
        if (digits.length() > 6) {
            for (int i = 0; i < digits.length(); i++) {
                out.add(digitWord(digits.charAt(i) - '0'));
            }
            return;
        }
        int n = Integer.parseInt(digits);
        if (n == 0) {
            out.add("nolla");
            return;
        }
        expandInt(n, out);
    }

    private static void expandInt(int n, List<String> out) {
        if (n >= 1000) {
            int thousands = n / 1000;
            if (thousands == 1) {
                out.add("tuhat");
            } else {
                expandInt(thousands, out);
                out.add("tuhatta");
            }
            n %= 1000;
        }
        if (n >= 100) {
            int hundreds = n / 100;
            if (hundreds == 1) {
                out.add("sata");
            } else {
                out.add(digitWord(hundreds));
                out.add("sataa");
            }
            n %= 100;
        }
        if (n >= 20) {
            out.add(digitWord(n / 10));
            out.add("kymmentä");
            n %= 10;
        } else if (n >= 11) {
            out.add(digitWord(n - 10));
            out.add("toista");
            return;
        } else if (n == 10) {
            out.add("kymmenen");
            return;
        }
        if (n > 0) {
            out.add(digitWord(n));
        }
    }

    private static String digitWord(int d) {
        return switch (d) {
            case 0 -> "nolla";
            case 1 -> "yksi";
            case 2 -> "kaksi";
            case 3 -> "kolme";
            case 4 -> "neljä";
            case 5 -> "viisi";
            case 6 -> "kuusi";
            case 7 -> "seitsemän";
            case 8 -> "kahdeksan";
            case 9 -> "yhdeksän";
            default -> "";
        };
    }
}

