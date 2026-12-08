package net.gahvila.gahvilacore.minestom.server.command;

import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.minestom.permission.GahvilaCorePermissions;
import net.gahvila.gahvilacore.minestom.world.PolarWorldHelper;
import net.hollowcube.polar.ChunkSelector;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Admin / console command to convert an Anvil world directory into a compressed {@code .polar} file.
 *
 * <p>Usage: {@code /polar convert <anvilDir> <outputFile> [minSection] [maxSection]}</p>
 */
public final class PolarCommand extends Command {

    private static final Logger LOGGER = LoggerFactory.getLogger(PolarCommand.class);
    private static final AtomicBoolean CONVERSION_IN_PROGRESS = new AtomicBoolean(false);

    public PolarCommand(GahvilaCoreMinestom core) {
        super("polar");
        setCondition((sender, commandString) -> isAdmin(core, sender));

        setDefaultExecutor((sender, ctx) -> sendUsage(sender));

        var convertLiteral = ArgumentType.Literal("convert");
        var anvilDirArg = ArgumentType.String("anvilDir");
        var outputFileArg = ArgumentType.String("outputFile");
        var minSectionArg = ArgumentType.Integer("minSection");
        var maxSectionArg = ArgumentType.Integer("maxSection");

        addSyntax((sender, ctx) -> handleConvert(
                sender,
                ctx.get(anvilDirArg),
                ctx.get(outputFileArg),
                PolarWorldHelper.DEFAULT_MIN_SECTION,
                PolarWorldHelper.DEFAULT_MAX_SECTION
        ), convertLiteral, anvilDirArg, outputFileArg);

        addSyntax((sender, ctx) -> handleConvert(
                sender,
                ctx.get(anvilDirArg),
                ctx.get(outputFileArg),
                ctx.get(minSectionArg),
                ctx.get(maxSectionArg)
        ), convertLiteral, anvilDirArg, outputFileArg, minSectionArg, maxSectionArg);
    }

    private static boolean isAdmin(GahvilaCoreMinestom core, CommandSender sender) {
        return core.hasPermission(sender, GahvilaCorePermissions.SERVER_ADMIN)
                || core.hasPermission(sender, GahvilaCorePermissions.COMMAND_ADMIN);
    }

    private static void sendUsage(CommandSender sender) {
        sender.sendMessage(toMM("Käyttö: <yellow>/polar convert <anvilDir> <outputFile> [minSection] [maxSection]</yellow>"));
    }

    private static void handleConvert(
            CommandSender sender,
            String rawAnvilDir,
            String rawOutputFile,
            int minSection,
            int maxSection
    ) {
        if (minSection > maxSection || minSection < -64 || maxSection > 64) {
            sender.sendMessage(toMM("Virheellinen sektioväli: <yellow>" + minSection + "</yellow>..<yellow>" + maxSection + "</yellow>."));
            return;
        }

        Path serverRoot = Path.of("").toAbsolutePath().normalize();
        Path anvilDir = serverRoot.resolve(rawAnvilDir).normalize();
        if (!anvilDir.startsWith(serverRoot)) {
            sender.sendMessage(toMM("Lähdekansion on oltava palvelimen hakemiston sisällä."));
            return;
        }
        if (!PolarWorldHelper.hasAnvilRegion(anvilDir)) {
            String escaped = MiniMessage.miniMessage().escapeTags(rawAnvilDir);
            sender.sendMessage(toMM("Anvil-maailmaa (<yellow>" + escaped + "</yellow>) ei löytynyt."));
            return;
        }

        String normalizedOutput = rawOutputFile.toLowerCase(Locale.ROOT).endsWith(".polar")
                ? rawOutputFile
                : rawOutputFile + ".polar";
        Path outputFile = serverRoot.resolve(normalizedOutput).normalize();
        if (!outputFile.startsWith(serverRoot)) {
            sender.sendMessage(toMM("Kohdetiedoston on oltava palvelimen hakemiston sisällä."));
            return;
        }

        if (!CONVERSION_IN_PROGRESS.compareAndSet(false, true)) {
            sender.sendMessage(toMM("Polar-muunnos on jo käynnissä."));
            return;
        }

        String escapedSrc = MiniMessage.miniMessage().escapeTags(serverRoot.relativize(anvilDir).toString());
        String escapedOut = MiniMessage.miniMessage().escapeTags(serverRoot.relativize(outputFile).toString());
        sender.sendMessage(toMM("Muunnetaan Anvil-maailma <yellow>" + escapedSrc + "</yellow> -> <yellow>" + escapedOut + "</yellow>..."));

        CompletableFuture.runAsync(() -> {
            try {
                PolarWorldHelper.ConversionStats stats = PolarWorldHelper.convertAnvilToPolar(
                        anvilDir,
                        outputFile,
                        minSection,
                        maxSection,
                        ChunkSelector.all()
                );
                String sizeText = formatSize(stats.outputBytes());
                LOGGER.info("[Polar] Converted '{}' -> '{}' ({} chunks, {}, {} ms).",
                        anvilDir, outputFile, stats.chunkCount(), sizeText, stats.elapsedMs());
                sender.sendMessage(toMM(
                        "Polar-muunnos valmis: <yellow>" + escapedOut + "</yellow> "
                                + "<gray>(</gray><yellow>" + stats.chunkCount() + "</yellow> <gray>chunkkia, </gray>"
                                + "<yellow>" + sizeText + "</yellow><gray>, </gray>"
                                + "<yellow>" + stats.elapsedMs() + " ms</yellow><gray>)</gray>."
                ));
            } catch (Exception ex) {
                LOGGER.error("[Polar] Conversion failed for '{}' -> '{}': {}", anvilDir, outputFile, ex.getMessage(), ex);
                String err = MiniMessage.miniMessage().escapeTags(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
                sender.sendMessage(toMM("<red>Polar-muunnos epäonnistui:</red> <gray>" + err + "</gray>"));
            } finally {
                CONVERSION_IN_PROGRESS.set(false);
            }
        });
    }

    private static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.ROOT, "%.1f KB", Math.max(0.1, bytes / 1024.0));
    }
}
