package net.gahvila.gahvilacore.minestom.permission;

import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockPermissionSpec;
import net.gahvila.gahvilacore.commandwhitelist.CommandWhitelistEngine;
import net.gahvila.gahvilacore.particles.ParticleEffectType;
import net.gahvila.gahvilacore.pets.PetDefinition;
import net.gahvila.gahvilacore.pets.PetRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Canonical permission nodes used by GahvilaCore on Minestom and suggested to LuckPerms
 * for {@code /lp} tab-completion.
 */
public final class GahvilaCorePermissions {

    public static final String SERVER_ADMIN = "gahvilacore.server.admin";
    public static final String ANTI_EXPLOIT_BYPASS = "gahvilacore.antiexploit.bypass";
    public static final String WHITELIST = "gahvilacore.command.whitelist";
    public static final String WHITELIST_BYPASS = "gahvilacore.whitelist.bypass";
    public static final String COMMAND_ADMIN = "gahvilacore.command.admin";
    public static final String COMMAND_FLY = "gahvilacore.command.fly";
    public static final String COMMAND_GAMEMODE = "gahvilacore.command.gamemode";
    public static final String COMMAND_GAMEMODE_OTHERS = "gahvilacore.command.gamemode.others";
    public static final String COMMAND_SPEED = "gahvilacore.command.speed";
    public static final String COMMAND_SPEED_OTHERS = "gahvilacore.command.speed.others";

    public static final String MUSIC_ADMIN = PlayerMusicBlockPermissionSpec.PERMISSION_ADMIN;
    public static final String MUSIC_USE = PlayerMusicBlockPermissionSpec.PERMISSION_USE;
    public static final String MUSIC_BYPASS = PlayerMusicBlockPermissionSpec.PERMISSION_BYPASS;
    public static final String MUSIC_RAYTRACING = PlayerMusicBlockPermissionSpec.PERMISSION_RAYTRACING;
    public static final String MUSIC_ACOUSTICS = PlayerMusicBlockPermissionSpec.PERMISSION_ACOUSTICS_ALIAS;
    public static final String MUSIC_LIMIT_UNLIMITED = PlayerMusicBlockPermissionSpec.PREFIX_LIMIT + "unlimited";
    public static final String MUSIC_RANGE_UNLIMITED = PlayerMusicBlockPermissionSpec.PREFIX_RANGE + "unlimited";
    public static final String MUSIC_SONGS_UNLIMITED = PlayerMusicBlockPermissionSpec.PREFIX_SONGS + "unlimited";

    public static final String COMMAND_WHITELIST_ADMIN = CommandWhitelistEngine.PERM_ADMIN;
    public static final String COMMAND_WHITELIST_ADMIN_ALT = CommandWhitelistEngine.PERM_ADMIN_ALT;
    public static final String COMMAND_WHITELIST_BYPASS = CommandWhitelistEngine.PERM_BYPASS;
    public static final String COMMAND_WHITELIST_BYPASS_ALT = CommandWhitelistEngine.PERM_BYPASS_ALT;

    public static final List<String> ALL_SUGGESTIONS;

    static {
        List<String> suggestions = new ArrayList<>(List.of(
                SERVER_ADMIN,
                ANTI_EXPLOIT_BYPASS,
                WHITELIST,
                WHITELIST_BYPASS,
                COMMAND_ADMIN,
                COMMAND_FLY,
                COMMAND_GAMEMODE,
                COMMAND_GAMEMODE_OTHERS,
                COMMAND_SPEED,
                COMMAND_SPEED_OTHERS,
                MUSIC_ADMIN,
                MUSIC_USE,
                MUSIC_BYPASS,
                MUSIC_RAYTRACING,
                MUSIC_ACOUSTICS,
                MUSIC_LIMIT_UNLIMITED,
                MUSIC_RANGE_UNLIMITED,
                MUSIC_SONGS_UNLIMITED,
                COMMAND_WHITELIST_ADMIN,
                COMMAND_WHITELIST_ADMIN_ALT,
                COMMAND_WHITELIST_BYPASS,
                COMMAND_WHITELIST_BYPASS_ALT
        ));
        suggestions.addAll(ParticleEffectType.getAllPermissionNodes());
        for (PetDefinition pet : PetRegistry.getDefault().getAll()) {
            suggestions.add(pet.permissionNode());
        }
        ALL_SUGGESTIONS = List.copyOf(suggestions);
    }

    private GahvilaCorePermissions() {}
}
