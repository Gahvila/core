package net.gahvila.gahvilacore.actionbar;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.object.SpriteObjectContents;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Composes two independent Adventure {@link Component} lines into a single ActionBar payload
 * compatible with GahvilaPack's {@code text.vsh} dual-line shader and {@code gahvila:space} pixel shifts.
 * <p>
 * Line 1 (top) is watermarked via {@code (1, 2, 3) mod 4} RGB LSBs plus {@link #LINE1_SHADOW}, while Line 2
 * (bottom) is sanitized so arbitrary colors never collide with the Line 1 shader watermark.
 */
public final class DualLineActionBarComposer {

    public static final Key SPACE_FONT = Key.key("gahvila", "space");
    public static final ShadowColor LINE1_SHADOW = ShadowColor.shadowColor(13, 14, 15, 255);

    private static final Pattern SPRITE_TAG_PATTERN = Pattern.compile(
            "<(?i:sprite):(?:\"([^\"]+)\"|'([^']+)'|([^:>\"'\\s]+))(?::(?:\"([^\"]+)\"|'([^']+)'|([^:>\"'\\s]+)))?>"
    );

    private DualLineActionBarComposer() {
    }

    /**
     * Combines {@code line1} (top, shader-lifted) and {@code line2} (bottom, baseline) into one centered
     * dual-line ActionBar component.
     */
    public static Component composeDualLine(Component line1, @Nullable Component line2) {
        Component safeLine1 = line1 != null ? line1 : Component.empty();
        if (line2 == null || line2.equals(Component.empty())) {
            return safeLine1;
        }
        int line1Px = estimatePixelWidth(safeLine1);
        int line2Px = estimatePixelWidth(line2);
        return composeDualLine(safeLine1, line1Px, line2, line2Px);
    }

    /**
     * Variant accepting precomputed pixel widths for high-frequency callers (e.g., animated lyrics).
     */
    public static Component composeDualLine(Component line1, int line1Px, Component line2, int line2Px) {
        Component liftedLine1 = applyLine1Lift(line1 != null ? line1 : Component.empty());
        if (liftedLine1.color() == null) {
            liftedLine1 = liftedLine1.color(TextColor.color(watermarkLine1Rgb(0xFFFFFF)));
        }
        liftedLine1 = liftedLine1.shadowColor(LINE1_SHADOW);

        Component safeLine2 = sanitizeLine2(line2 != null ? line2 : Component.empty());

        int rewindPx = (line1Px + line2Px) / 2;
        int restorePx = rewindPx - line2Px;

        TextComponent.Builder builder = Component.text();
        builder.append(liftedLine1);
        appendSpaceShift(builder, -rewindPx);
        builder.append(safeLine2);
        appendSpaceShift(builder, restorePx);
        return builder.build();
    }

    public static int watermarkLine1Rgb(int rgb) {
        int r = ((rgb >> 16) & 0xFC) | 1;
        int g = ((rgb >> 8) & 0xFC) | 2;
        int b = (rgb & 0xFC) | 3;
        if (r < 64 && g < 64 && b < 64) {
            r = 65;
        }
        return (r << 16) | (g << 8) | b;
    }

    public static boolean isLine1Watermark(int rgb) {
        return (((rgb >> 16) & 0xFF) % 4 == 1)
                && (((rgb >> 8) & 0xFF) % 4 == 2)
                && ((rgb & 0xFF) % 4 == 3);
    }

    public static int sanitizeLine2Rgb(int rgb) {
        if (!isLine1Watermark(rgb)) {
            return rgb;
        }
        // Flip the lowest bit of the blue channel so (b % 4) moves from 3 -> 2
        return rgb ^ 0x01;
    }

    public static Component applyLine1Lift(Component component) {
        Component updated = component;
        TextColor color = updated.color();
        if (color != null) {
            updated = updated.color(TextColor.color(watermarkLine1Rgb(color.value())));
        }
        List<Component> children = updated.children();
        if (!children.isEmpty()) {
            List<Component> mapped = new ArrayList<>(children.size());
            for (Component child : children) {
                mapped.add(applyLine1Lift(child));
            }
            updated = updated.children(mapped);
        }
        return updated;
    }

    public static Component sanitizeLine2(Component component) {
        Component updated = component;
        TextColor color = updated.color();
        if (color != null) {
            int sanitized = sanitizeLine2Rgb(color.value());
            if (sanitized != color.value()) {
                updated = updated.color(TextColor.color(sanitized));
            }
        }
        if (LINE1_SHADOW.equals(updated.shadowColor())) {
            updated = updated.shadowColor(null);
        }
        List<Component> children = updated.children();
        if (!children.isEmpty()) {
            List<Component> mapped = new ArrayList<>(children.size());
            for (Component child : children) {
                mapped.add(sanitizeLine2(child));
            }
            updated = updated.children(mapped);
        }
        return updated;
    }

    public static void appendSpaceShift(TextComponent.Builder builder, int pixels) {
        if (pixels == 0) {
            return;
        }
        boolean negative = pixels < 0;
        int remaining = Math.abs(pixels);
        char base = negative ? '\uE100' : '\uE110';
        StringBuilder sb = new StringBuilder();
        while (remaining >= 512) {
            sb.append((char) (base + 9));
            remaining -= 512;
        }
        for (int bit = 8; bit >= 0; bit--) {
            int step = 1 << bit;
            if ((remaining & step) != 0) {
                sb.append((char) (base + bit));
            }
        }
        if (!sb.isEmpty()) {
            builder.append(Component.text(sb.toString()).font(SPACE_FONT));
        }
    }

    public static int estimatePixelWidth(@Nullable Component component) {
        return estimatePixelWidth(component, false);
    }

    private static int estimatePixelWidth(@Nullable Component component, boolean inheritedBold) {
        if (component == null) {
            return 0;
        }
        TextDecoration.State boldState = component.decoration(TextDecoration.BOLD);
        boolean bold = switch (boldState) {
            case TRUE -> true;
            case FALSE -> false;
            case NOT_SET -> inheritedBold;
        };

        int total = 0;
        if (component instanceof TextComponent tc) {
            if (!SPACE_FONT.equals(tc.font())) {
                total += defaultFontStringPx(tc.content(), bold);
            }
        } else if (component instanceof ObjectComponent) {
            total += 9;
        }

        for (Component child : component.children()) {
            total += estimatePixelWidth(child, bold);
        }
        return total;
    }

    public static int defaultFontStringPx(@Nullable String text, boolean bold) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int total = 0;
        if (text.indexOf('<') >= 0 && text.toLowerCase(Locale.ROOT).contains("<sprite:")) {
            Matcher m = SPRITE_TAG_PATTERN.matcher(text);
            int last = 0;
            while (m.find()) {
                if (m.start() > last) {
                    total += plainRangePx(text, last, m.start(), bold);
                }
                if (isValidSpriteMatch(m)) {
                    total += 9;
                } else {
                    total += plainRangePx(text, m.start(), m.end(), bold);
                }
                last = m.end();
            }
            if (last < text.length()) {
                total += plainRangePx(text, last, text.length(), bold);
            }
            return total;
        }
        return plainRangePx(text, 0, text.length(), bold);
    }

    private static int plainRangePx(String text, int start, int end, boolean bold) {
        int total = 0;
        for (int i = start; i < end; ) {
            int cp = text.codePointAt(i);
            total += defaultFontCodePointPx(cp);
            if (bold) {
                total += 1;
            }
            i += Character.charCount(cp);
        }
        return total;
    }

    private static boolean isValidSpriteMatch(Matcher m) {
        String first = m.group(1) != null ? m.group(1) : (m.group(2) != null ? m.group(2) : m.group(3));
        String second = m.group(4) != null ? m.group(4) : (m.group(5) != null ? m.group(5) : m.group(6));
        if (first == null || first.isEmpty()) {
            return false;
        }
        try {
            if (second != null && !second.isEmpty()) {
                SpriteObjectContents unused = net.kyori.adventure.text.object.ObjectContents.sprite(Key.key(first), Key.key(second));
                return unused != null;
            }
            SpriteObjectContents unused = net.kyori.adventure.text.object.ObjectContents.sprite(Key.key(first));
            return unused != null;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static int defaultFontCodePointPx(int cp) {
        return switch (cp) {
            case ' ' -> 4;
            case '!', '.', ',', ':', ';', '|', 'i', '\'', '·', '¡', '¦' -> 2;
            case '`', 'l', '‘', '’', '！', '：', '；', '´', '¨', '¸' -> 3;
            case 'I', 't', '[', ']', '(', ')', '{', '}', '"', '*', '•',
                 '（', '）', '、', '。', '・', 'ì', 'í', 'î', 'ï', 'Ì', 'Í', 'Î', 'Ï', '°', '¹' -> 4;
            case 'f', 'k', '<', '>', '“', '”', '‐', '‑', '‒', '–',
                 '「', '」', '『', '』', '【', '】', '？' -> 5;
            case '…' -> 6;
            case '~', '@', '«', '»', '—', '―', '♪', '♫', '▶', '♥', '♡', '★', '☆' -> 7;
            case 'ー', '〜', '～' -> 8;
            case '⇅' -> 9;
            default -> {
                if (cp <= 0xFF) {
                    yield 6;
                }
                if (cp >= 0xFF10 && cp <= 0xFF5A) {
                    // Fullwidth Latin digits & letters in Unifont average 6px advance
                    yield 6;
                }
                if (cp >= 0xFF61 && cp <= 0xFF9F) {
                    // Halfwidth Katakana in Unifont average 5px advance
                    yield 5;
                }
                if (cp >= 0x2E80) {
                    // CJK ideographs, Hiragana, Katakana, Hangul in MC Unifont = 9px advance (8px glyph + 1px gap)
                    yield 9;
                }
                yield 6;
            }
        };
    }
}
