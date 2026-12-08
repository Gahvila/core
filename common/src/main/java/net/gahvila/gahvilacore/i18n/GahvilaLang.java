package net.gahvila.gahvilacore.i18n;

import net.gahvila.gahvilacore.utils.MiniMessageUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * Shared thread-safe localization hub for GahvilaCore (Velocity, Paper, Minestom)
 * and external plugins (such as Aula).
 *
 * <p>Every player defaults to {@link Language#FI} until an explicit preference is loaded from
 * MariaDB or synced from Velocity over {@code gahvila:profile}.</p>
 */
public final class GahvilaLang {

    private static final Map<UUID, Language> CACHE = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<BiConsumer<UUID, Language>> CHANGE_LISTENERS = new CopyOnWriteArrayList<>();

    private GahvilaLang() {
    }

    /** Returns the player's active language, defaulting to {@link Language#FI}. */
    public static Language get(@Nullable UUID uuid) {
        if (uuid == null) {
            return Language.DEFAULT;
        }
        return CACHE.getOrDefault(uuid, Language.DEFAULT);
    }

    public static boolean isEnglish(@Nullable UUID uuid) {
        return get(uuid) == Language.EN;
    }

    public static boolean isFinnish(@Nullable UUID uuid) {
        return get(uuid) == Language.FI;
    }

    /**
     * Updates the cached language for {@code uuid} and notifies listeners if it changed.
     */
    public static void setCached(@Nullable UUID uuid, @Nullable Language language) {
        if (uuid == null) {
            return;
        }
        Language next = language != null ? language : Language.DEFAULT;
        Language prev = CACHE.put(uuid, next);
        if (prev != next) {
            for (BiConsumer<UUID, Language> listener : CHANGE_LISTENERS) {
                try {
                    listener.accept(uuid, next);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Populates cache only if no value has been synced yet (used by async DB fallback preloads). */
    public static void setCachedIfAbsent(@Nullable UUID uuid, @Nullable Language language) {
        if (uuid == null) {
            return;
        }
        Language next = language != null ? language : Language.DEFAULT;
        Language existing = CACHE.putIfAbsent(uuid, next);
        if (existing == null && next != Language.DEFAULT) {
            for (BiConsumer<UUID, Language> listener : CHANGE_LISTENERS) {
                try {
                    listener.accept(uuid, next);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static void clear(@Nullable UUID uuid) {
        if (uuid != null) {
            CACHE.remove(uuid);
        }
    }

    public static void clearAll() {
        CACHE.clear();
    }

    /**
     * Registers a listener invoked whenever a player's active language changes (e.g. for sub-plugins
     * like Aula to immediately refresh scoreboards, NPCs, holograms, or hotbar items).
     */
    public static void addChangeListener(BiConsumer<UUID, Language> listener) {
        if (listener != null) {
            CHANGE_LISTENERS.addIfAbsent(listener);
        }
    }

    public static void removeChangeListener(BiConsumer<UUID, Language> listener) {
        if (listener != null) {
            CHANGE_LISTENERS.remove(listener);
        }
    }

    // -------------------------------------------------------------------------
    // Formatting & MiniMessage helpers
    // -------------------------------------------------------------------------

    public static String raw(Language lang, LangKey key, Object... args) {
        return format(key.raw(lang != null ? lang : Language.DEFAULT), args);
    }

    public static String raw(@Nullable UUID uuid, LangKey key, Object... args) {
        return raw(get(uuid), key, args);
    }

    public static Component mm(Language lang, LangKey key, Object... args) {
        return MiniMessageUtils.toMM(raw(lang, key, args));
    }

    public static Component mm(@Nullable UUID uuid, LangKey key, Object... args) {
        return MiniMessageUtils.toMM(raw(uuid, key, args));
    }

    public static Component plain(Language lang, LangKey key, Object... args) {
        return Component.text(raw(lang, key, args));
    }

    public static Component plain(@Nullable UUID uuid, LangKey key, Object... args) {
        return Component.text(raw(uuid, key, args));
    }

    /** Inline picker for dynamic or plugin-specific strings. */
    public static String pick(Language lang, String fi, String en) {
        return (lang != null ? lang : Language.DEFAULT).pick(fi, en);
    }

    public static String pick(@Nullable UUID uuid, String fi, String en) {
        return get(uuid).pick(fi, en);
    }

    public static Component mmPick(Language lang, String fi, String en) {
        return MiniMessageUtils.toMM(pick(lang, fi, en));
    }

    public static Component mmPick(@Nullable UUID uuid, String fi, String en) {
        return MiniMessageUtils.toMM(pick(uuid, fi, en));
    }

    public static String escape(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return MiniMessage.miniMessage().escapeTags(raw);
    }

    /**
     * Fast positional placeholder replacement for {@code {0}}, {@code {1}}, ... without regex overhead.
     */
    public static String format(String template, Object... args) {
        if (template == null || args == null || args.length == 0) {
            return template != null ? template : "";
        }
        String result = template;
        for (int i = 0; i < args.length; i++) {
            String token = "{" + i + "}";
            if (result.contains(token)) {
                String val = args[i] != null ? String.valueOf(args[i]) : "";
                result = result.replace(token, val);
            }
        }
        return result;
    }
}
