package net.gahvila.gahvilacore.minestom.server.logging;

import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.Configurator;
import ch.qos.logback.classic.spi.ConfiguratorRank;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.rolling.RollingFileAppender;
import ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy;
import ch.qos.logback.core.spi.ContextAwareBase;
import ch.qos.logback.core.util.FileSize;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Programmatic Logback {@link Configurator} service avoiding JAXP/Joran XML parsing on startup
 * while providing ANSI console output, async rolling gzip file logs ({@code logs/latest.log} +
 * {@code logs/yyyy-MM-dd.i.log.gz}), and library noise suppression.
 */
@ConfiguratorRank(ConfiguratorRank.CUSTOM_NORMAL_PRIORITY)
public final class GahvilaLogbackConfigurator extends ContextAwareBase implements Configurator {

    @Override
    public ExecutionStatus configure(LoggerContext context) {
        if (System.getProperty("logback.configurationFile") != null) {
            return ExecutionStatus.NEUTRAL;
        }

        String logDir = System.getProperty("gahvila.log.dir",
                System.getProperty("aula.log.dir", "logs"));
        String levelProp = System.getProperty("gahvila.log.level",
                System.getProperty("aula.log.level", "INFO"));
        Level rootLevel = Level.toLevel(levelProp.trim().toUpperCase(Locale.ROOT), Level.INFO);

        PatternLayoutEncoder consoleEncoder = new PatternLayoutEncoder();
        consoleEncoder.setContext(context);
        consoleEncoder.setCharset(StandardCharsets.UTF_8);
        consoleEncoder.setPattern("%gray([%d{HH:mm:ss}]) %highlight([%-5level]) %cyan([%logger{0}]): %msg%n%ex");
        consoleEncoder.start();

        ConsoleAppender<ILoggingEvent> consoleAppender = new ConsoleAppender<>();
        consoleAppender.setContext(context);
        consoleAppender.setName("CONSOLE");
        consoleAppender.setEncoder(consoleEncoder);
        consoleAppender.start();

        PatternLayoutEncoder fileEncoder = new PatternLayoutEncoder();
        fileEncoder.setContext(context);
        fileEncoder.setCharset(StandardCharsets.UTF_8);
        fileEncoder.setPattern("[%d{yyyy-MM-dd HH:mm:ss.SSS}] [%thread/%-5level] [%logger{36}]: %replace(%msg){'\\x1B\\[[0-9;]*[mK]', ''}%n%ex");
        fileEncoder.start();

        RollingFileAppender<ILoggingEvent> fileAppender = new RollingFileAppender<>();
        fileAppender.setContext(context);
        fileAppender.setName("FILE");
        fileAppender.setFile(logDir + "/latest.log");
        fileAppender.setAppend(true);
        fileAppender.setEncoder(fileEncoder);

        SizeAndTimeBasedRollingPolicy<ILoggingEvent> rollingPolicy = new SizeAndTimeBasedRollingPolicy<>();
        rollingPolicy.setContext(context);
        rollingPolicy.setParent(fileAppender);
        rollingPolicy.setFileNamePattern(logDir + "/%d{yyyy-MM-dd}.%i.log.gz");
        rollingPolicy.setMaxFileSize(FileSize.valueOf("25MB"));
        rollingPolicy.setMaxHistory(30);
        rollingPolicy.setTotalSizeCap(FileSize.valueOf("500MB"));
        rollingPolicy.setCleanHistoryOnStart(true);
        rollingPolicy.start();

        fileAppender.setRollingPolicy(rollingPolicy);
        fileAppender.start();

        AsyncAppender asyncFile = new AsyncAppender();
        asyncFile.setContext(context);
        asyncFile.setName("ASYNC_FILE");
        asyncFile.setQueueSize(4096);
        asyncFile.setDiscardingThreshold(0);
        asyncFile.setNeverBlock(true);
        asyncFile.addAppender(fileAppender);
        asyncFile.start();

        context.getLogger("com.zaxxer.hikari").setLevel(Level.WARN);
        context.getLogger("org.mariadb.jdbc").setLevel(Level.WARN);
        context.getLogger("io.netty").setLevel(Level.WARN);

        Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        root.setLevel(rootLevel);
        root.addAppender(consoleAppender);
        root.addAppender(asyncFile);

        return ExecutionStatus.DO_NOT_INVOKE_NEXT_IF_ANY;
    }
}
