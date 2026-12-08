package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.actionbar.DualLineActionBarComposer;
import net.gahvila.gahvilacore.utils.MiniMessageUtils;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Pixel-exact helper for GahvilaPack's custom {@code gahvila:smallcaps} 5px Minecraft bitmap font.
 * <p>
 * Every advance matches {@code assets/gahvila/textures/font/smallcaps.png} and {@code smallcaps.json}
 * byte-for-byte so centered multi-column dialogs stay locked to {@code 0.0px} shift.
 */
public final class SmallcapsFont {

    public static final Key FONT = Key.key("gahvila", "smallcaps");

    private SmallcapsFont() {}

    @NotNull
    public static Component text(@NotNull String text, @NotNull TextColor color) {
        return Component.text(text, color).font(FONT);
    }

    @NotNull
    public static Component mm(@NotNull String miniMessage) {
        return MiniMessageUtils.toMM(miniMessage).font(FONT);
    }

    /**
     * Exact rendered advance (in Minecraft GUI pixels) of a single code point in {@code gahvila:smallcaps}.
     * Unknown characters fall back to {@code minecraft:default} via the font's reference provider.
     */
    public static int charPx(int cp) {
        return switch (cp) {
            case ':', '.', ',', '!', '·', '|', '\'' -> 2;
            case ' ', '(', ')' -> 3;
            case 'I', 'L', 'T', 'i', 'l', 't', '-', '+', '<', '>', '/' -> 4;
            case 'M', 'V', 'W', 'X', 'Y', 'm', 'v', 'w', 'x', 'y', '#', '%', '«', '»' -> 6;
            case 'Ä', 'Ö', 'Å', 'ä', 'ö', 'å', '?' -> 5;
            default -> {
                if ((cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') || (cp >= '0' && cp <= '9')) {
                    yield 5;
                }
                yield DualLineActionBarComposer.defaultFontCodePointPx(cp);
            }
        };
    }

    public static int stringPx(@Nullable String text, boolean bold) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            total += charPx(cp);
            if (bold) {
                total += 1;
            }
            i += Character.charCount(cp);
        }
        return total;
    }

    @NotNull
    public static String fitPx(@Nullable String text, int maxPx, boolean bold) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String t = text.trim();
        if (stringPx(t, bold) <= maxPx) {
            return t;
        }
        int ellipsisPx = stringPx("...", bold);
        int px = 0;
        int end = 0;
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            int w = charPx(cp) + (bold ? 1 : 0);
            if (px + w + ellipsisPx > maxPx) {
                break;
            }
            px += w;
            i += Character.charCount(cp);
            end = i;
        }
        String prefix = trimTrailingDelimiters(t.substring(0, end));
        return (prefix.isEmpty() ? t.substring(0, end).trim() : prefix) + "...";
    }

    /**
     * Strips dangling trailing punctuation/brackets (e.g. {@code "Gesture ("} -> {@code "Gesture"})
     * so truncated titles, artists, and headers never end with awkward open delimiters before {@code "..."}.
     */
    @NotNull
    public static String trimTrailingDelimiters(@NotNull String raw) {
        int end = raw.length();
        while (end > 0) {
            char c = raw.charAt(end - 1);
            if (Character.isWhitespace(c)
                    || c == '(' || c == '[' || c == '{'
                    || c == '（' || c == '「' || c == '『' || c == '【'
                    || c == '-' || c == '–' || c == '—'
                    || c == ',' || c == '/' || c == ':' || c == ';'
                    || c == '&' || c == '+' || c == '·') {
                end--;
            } else {
                break;
            }
        }
        return raw.substring(0, end);
    }
}
