package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.music.engine.gmus.GmusCoverArt;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Renders arbitrary embedded {@link GmusCoverArt} into cached, zero-pack-reload Minecraft
 * {@link Component} pixel mosaics using the static white pixel glyphs and inline negative
 * space advances in {@code gahvila:music_ui}.
 */
public final class MusicCoverArtRenderer {

    public static final Key MUSIC_UI_FONT = Key.key("gahvila", "music_ui");

    private static final char CARD16_ROW_BASE = '\uE300';  // 16 rows (height=24, ascent=7, y=4..19)
    private static final char DOCK10_ROW_BASE = '\uE310';  // 10 rows (height=10, ascent=8, y=0..9)
    private static final char LIST8_ROW_BASE = '\uE320';   // 8 rows  (height=8,  ascent=7, y=0..7)
    private static final char SPACE_MINUS_8 = '\uE3FC';
    private static final char SPACE_MINUS_10 = '\uE3FD';
    private static final char SPACE_MINUS_1 = '\uE3FE';
    private static final char SPACE_MINUS_16 = '\uE3FF';

    private static final Map<GmusCoverArt, Component> CARD16_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<GmusCoverArt, Component> DOCK10_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<GmusCoverArt, Component> LIST8_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private MusicCoverArtRenderer() {}

    /**
     * Renders a {@code 16x16} true-color album cover positioned at {@code y = 4..19} inside
     * the {@code 54x24} Home card frame. Guaranteed exact horizontal advance: {@code 16px}.
     */
    @NotNull
    public static Component renderCard16(@NotNull GmusCoverArt cover) {
        return CARD16_CACHE.computeIfAbsent(cover, c -> buildMosaic(c, 16, CARD16_ROW_BASE, SPACE_MINUS_16));
    }

    /**
     * Renders a {@code 10x10} true-color album cover matching the {@code 10x10} bottom dock
     * disc slot ({@code height = 10, ascent = 8}). Guaranteed exact horizontal advance: {@code 10px}.
     */
    @NotNull
    public static Component renderDock10(@NotNull GmusCoverArt cover) {
        return DOCK10_CACHE.computeIfAbsent(cover, c -> buildMosaic(c, 10, DOCK10_ROW_BASE, SPACE_MINUS_10));
    }

    /**
     * Renders an {@code 8x8} true-color album cover matching the {@code 8x8} list row icon slots
     * ({@code height = 8, ascent = 7}). Guaranteed exact horizontal advance: {@code 8px}.
     */
    @NotNull
    public static Component renderList8(@NotNull GmusCoverArt cover) {
        return LIST8_CACHE.computeIfAbsent(cover, c -> buildMosaic(c, 8, LIST8_ROW_BASE, SPACE_MINUS_8));
    }

    @NotNull
    private static Component buildMosaic(
            @NotNull GmusCoverArt source,
            int dim,
            char rowGlyphBase,
            char rowRewindChar
    ) {
        GmusCoverArt grid = (source.width() == dim && source.height() == dim)
                ? source
                : source.resize(dim, dim);

        TextComponent.Builder root = Component.text()
                .font(MUSIC_UI_FONT)
                .shadowColor(ShadowColor.none());

        String rewindStr = String.valueOf(rowRewindChar);
        StringBuilder runBuf = new StringBuilder(dim * 2);

        for (int y = 0; y < dim; y++) {
            char pixelChar = (char) (rowGlyphBase + y);
            int x = 0;
            while (x < dim) {
                int rgb = grid.rgbAt(x, y);
                runBuf.setLength(0);
                runBuf.append(pixelChar).append(SPACE_MINUS_1);
                x++;
                // Merge adjacent identical RGB pixels on the same row into a single span (lossless)
                while (x < dim && grid.rgbAt(x, y) == rgb) {
                    runBuf.append(pixelChar).append(SPACE_MINUS_1);
                    x++;
                }
                root.append(Component.text(runBuf.toString(), TextColor.color(rgb)));
            }
            if (y + 1 < dim) {
                root.append(Component.text(rewindStr));
            }
        }
        return root.build();
    }
}
