package net.gahvila.gahvilacore.Music.PlayerMusicBlocks;

import com.plotsquared.bukkit.util.BukkitUtil;
import com.plotsquared.core.plot.Plot;
import com.plotsquared.core.plot.PlotArea;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Protection and region integration for Player MusicBlocks across
 * PlotSquared 7.6.0, CrashClaim, WorldGuard, and Bukkit event fallback.
 */
public final class MusicBlockProtectionHook {

    private enum CheckResult {
        ALLOWED,
        DENIED,
        NOT_APPLICABLE,
        ERROR
    }

    private MusicBlockProtectionHook() {}

    public static boolean canBuildAt(Player player, Location location) {
        if (player == null || location == null || location.getWorld() == null) {
            return false;
        }
        if (PlayerMusicBlockPermissions.isAdmin(player)) {
            return true;
        }

        boolean anyApiHandled = false;
        boolean apiError = false;

        // 1. PlotSquared 7.6.0
        if (isEnabled("PlotSquared")) {
            CheckResult ps = PlotSquaredBridge.canBuild(player, location);
            if (ps == CheckResult.DENIED) return false;
            if (ps == CheckResult.ALLOWED) anyApiHandled = true;
            if (ps == CheckResult.ERROR) apiError = true;
        }

        // 2. CrashClaim
        if (isEnabled("CrashClaim")) {
            CheckResult cc = CrashClaimBridge.canBuild(player, location);
            if (cc == CheckResult.DENIED) return false;
            if (cc == CheckResult.ALLOWED) anyApiHandled = true;
            if (cc == CheckResult.ERROR) apiError = true;
        }

        // 3. WorldGuard
        if (isEnabled("WorldGuard")) {
            CheckResult wg = WorldGuardBridge.canBuild(player, location);
            if (wg == CheckResult.DENIED) return false;
            if (wg == CheckResult.ALLOWED) anyApiHandled = true;
            if (wg == CheckResult.ERROR) apiError = true;
        }

        // 4. Fallback check (when APIs fail or no known protection plugin covered the location)
        if (apiError || !anyApiHandled) {
            return checkBukkitFallbackBuild(player, location);
        }

        return !isWithinVanillaSpawnProtection(player, location);
    }

    /**
     * Determines whether a player can edit/manage an existing Player MusicBlock.
     * Owners, admins/bypass, PlotSquared plot members/trustees, and CrashClaim players with BUILD permission in the claim are permitted.
     */
    public static boolean canManageBlock(Player player, UUID ownerUuid, Location blockLocation) {
        if (player == null || ownerUuid == null) {
            return false;
        }
        if (ownerUuid.equals(player.getUniqueId()) || PlayerMusicBlockPermissions.isAdmin(player)) {
            return true;
        }
        if (blockLocation == null || blockLocation.getWorld() == null) {
            return false;
        }

        UUID playerUuid = player.getUniqueId();

        // PlotSquared: owners, trusted, and members can edit musicblocks in their plot
        if (isEnabled("PlotSquared")) {
            if (PlotSquaredBridge.isTrustedOrMember(playerUuid, blockLocation)) {
                return true;
            }
        }

        // CrashClaim: claim owner or players with BUILD route in the claim can edit
        if (isEnabled("CrashClaim")) {
            if (CrashClaimBridge.hasClaimBuildPermission(playerUuid, blockLocation)) {
                return true;
            }
        }

        return false;
    }

    /**
     * PlotSquared audibility rule: if the MusicBlock is inside a PlotSquared plot,
     * the listener must also be inside the exact same base plot (roads and neighboring plots cannot hear it).
     */
    public static boolean canHearInPlot(Location listenerLoc, Location blockLoc) {
        if (listenerLoc == null || blockLoc == null
                || listenerLoc.getWorld() == null || blockLoc.getWorld() == null
                || !listenerLoc.getWorld().equals(blockLoc.getWorld())) {
            return false;
        }
        if (!isEnabled("PlotSquared")) {
            return true;
        }
        return PlotSquaredBridge.isInSamePlot(listenerLoc, blockLoc);
    }

    private static boolean isEnabled(String pluginName) {
        Plugin plugin = Bukkit.getPluginManager().getPlugin(pluginName);
        return plugin != null && plugin.isEnabled();
    }

    private static boolean isWithinVanillaSpawnProtection(Player player, Location location) {
        if (player.isOp()) return false;
        int radius = Bukkit.getServer().getSpawnRadius();
        if (radius <= 0) return false;
        World world = location.getWorld();
        if (world == null || world.getEnvironment() != World.Environment.NORMAL) return false;
        Location spawn = world.getSpawnLocation();
        int dx = Math.abs(location.getBlockX() - spawn.getBlockX());
        int dz = Math.abs(location.getBlockZ() - spawn.getBlockZ());
        return dx <= radius && dz <= radius;
    }

    private static boolean checkBukkitFallbackBuild(Player player, Location location) {
        if (isWithinVanillaSpawnProtection(player, location)) {
            return false;
        }
        try {
            Block block = location.getBlock();
            Block against = block.getRelative(BlockFace.DOWN);
            BlockPlaceEvent synthetic = new BlockPlaceEvent(
                    block,
                    block.getState(),
                    against,
                    new ItemStack(Material.STONE),
                    player,
                    true,
                    EquipmentSlot.HAND
            );
            Bukkit.getPluginManager().callEvent(synthetic);
            return !synthetic.isCancelled() && synthetic.canBuild();
        } catch (Throwable t) {
            return false;
        }
    }

    // =========================================================================
    // Isolated Bridges
    // =========================================================================

    private static final class PlotSquaredBridge {
        static CheckResult canBuild(Player player, Location location) {
            try {
                com.plotsquared.core.location.Location psLoc = BukkitUtil.adapt(location);
                PlotArea area = psLoc.getPlotArea();
                if (area == null) {
                    return CheckResult.NOT_APPLICABLE;
                }
                Plot plot = psLoc.getPlot();
                if (plot == null) {
                    return player.hasPermission("plots.admin.build.road")
                            ? CheckResult.ALLOWED : CheckResult.DENIED;
                }
                if (!plot.hasOwner()) {
                    return player.hasPermission("plots.admin.build.unowned")
                            ? CheckResult.ALLOWED : CheckResult.DENIED;
                }
                UUID uuid = player.getUniqueId();
                if (plot.isDenied(uuid) && !player.hasPermission("plots.admin.build.other")) {
                    return CheckResult.DENIED;
                }
                if (plot.isAdded(uuid) || player.hasPermission("plots.admin.build.other")) {
                    return CheckResult.ALLOWED;
                }
                return CheckResult.DENIED;
            } catch (Throwable t) {
                return CheckResult.ERROR;
            }
        }

        static boolean isTrustedOrMember(UUID playerUuid, Location location) {
            try {
                com.plotsquared.core.location.Location psLoc = BukkitUtil.adapt(location);
                Plot plot = psLoc.getPlot();
                if (plot == null || !plot.hasOwner()) {
                    return false;
                }
                return !plot.isDenied(playerUuid) && plot.isAdded(playerUuid);
            } catch (Throwable t) {
                return false;
            }
        }

        static boolean isInSamePlot(Location listenerLoc, Location blockLoc) {
            try {
                com.plotsquared.core.location.Location psBlock = BukkitUtil.adapt(blockLoc);
                PlotArea blockArea = psBlock.getPlotArea();
                if (blockArea == null) {
                    return true;
                }
                Plot blockPlot = psBlock.getPlot();
                com.plotsquared.core.location.Location psListener = BukkitUtil.adapt(listenerLoc);
                Plot listenerPlot = psListener.getPlot();

                if (blockPlot == null) {
                    return psListener.getPlotArea() == null || listenerPlot == null;
                }
                if (listenerPlot == null) {
                    return false;
                }
                return blockPlot.getBasePlot(false).equals(listenerPlot.getBasePlot(false));
            } catch (Throwable t) {
                return true;
            }
        }
    }

    private static final class WorldGuardBridge {
        static CheckResult canBuild(Player player, Location location) {
            try {
                RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
                RegionQuery query = container.createQuery();
                LocalPlayer localPlayer = WorldGuardPlugin.inst().wrapPlayer(player);
                if (WorldGuard.getInstance().getPlatform().getSessionManager().hasBypass(localPlayer, localPlayer.getWorld())) {
                    return CheckResult.ALLOWED;
                }
                boolean allowed = query.testBuild(BukkitAdapter.adapt(location), localPlayer, Flags.BUILD);
                return allowed ? CheckResult.ALLOWED : CheckResult.DENIED;
            } catch (Throwable t) {
                return CheckResult.ERROR;
            }
        }
    }

    /**
     * Reflection bridge for CrashClaim to prevent any Paper circular-dependency issue
     * since CrashClaim declares GahvilaCore as a required dependency.
     */
    private static final class CrashClaimBridge {
        private static volatile boolean initialized = false;
        private static volatile boolean available = false;

        private static Method getApiMethod;
        private static Method getClaimMethod;
        private static Method getPermHelperMethod;
        private static Method helperHasPermMethod;
        private static Object routeBuild;

        private static void ensureInit(Plugin ccPlugin) {
            if (initialized) return;
            synchronized (CrashClaimBridge.class) {
                if (initialized) return;
                try {
                    ClassLoader cl = ccPlugin.getClass().getClassLoader();
                    Class<?> ccMainClass = Class.forName("net.crashcraft.crashclaim.CrashClaim", true, cl);
                    Class<?> apiClass = Class.forName("net.crashcraft.crashclaim.api.CrashClaimAPI", true, cl);
                    Class<?> permHelperClass = Class.forName("net.crashcraft.crashclaim.permissions.PermissionHelper", true, cl);
                    @SuppressWarnings("unchecked")
                    Class<? extends Enum> routeEnum = (Class<? extends Enum>) Class.forName("net.crashcraft.crashclaim.permissions.PermissionRoute", true, cl);

                    getApiMethod = ccMainClass.getMethod("getApi");
                    getClaimMethod = apiClass.getMethod("getClaim", Location.class);
                    getPermHelperMethod = apiClass.getMethod("getPermissionHelper");
                    helperHasPermMethod = permHelperClass.getMethod("hasPermission", UUID.class, Location.class, routeEnum);
                    @SuppressWarnings("unchecked")
                    Object buildVal = Enum.valueOf(routeEnum, "BUILD");
                    routeBuild = buildVal;
                    available = true;
                } catch (Throwable t) {
                    available = false;
                } finally {
                    initialized = true;
                }
            }
        }

        static CheckResult canBuild(Player player, Location location) {
            try {
                Plugin ccPlugin = Bukkit.getPluginManager().getPlugin("CrashClaim");
                if (ccPlugin == null || !ccPlugin.isEnabled()) return CheckResult.NOT_APPLICABLE;
                ensureInit(ccPlugin);
                if (!available) return CheckResult.ERROR;

                Object api = getApiMethod.invoke(ccPlugin);
                if (api == null) return CheckResult.ERROR;
                Object claim = getClaimMethod.invoke(api, location);
                if (claim == null) return CheckResult.NOT_APPLICABLE;

                Object helper = getPermHelperMethod.invoke(api);
                if (helper == null) return CheckResult.ERROR;
                Object res = helperHasPermMethod.invoke(helper, player.getUniqueId(), location, routeBuild);
                return Boolean.TRUE.equals(res) ? CheckResult.ALLOWED : CheckResult.DENIED;
            } catch (Throwable t) {
                return CheckResult.ERROR;
            }
        }

        static boolean hasClaimBuildPermission(UUID playerUuid, Location location) {
            try {
                Plugin ccPlugin = Bukkit.getPluginManager().getPlugin("CrashClaim");
                if (ccPlugin == null || !ccPlugin.isEnabled()) return false;
                ensureInit(ccPlugin);
                if (!available) return false;

                Object api = getApiMethod.invoke(ccPlugin);
                if (api == null) return false;
                Object claim = getClaimMethod.invoke(api, location);
                if (claim == null) return false; // Never grant rights in unclaimed wilderness

                Object helper = getPermHelperMethod.invoke(api);
                if (helper == null) return false;
                Object res = helperHasPermMethod.invoke(helper, playerUuid, location, routeBuild);
                return Boolean.TRUE.equals(res);
            } catch (Throwable t) {
                return false;
            }
        }
    }
}

