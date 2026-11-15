package net.gahvila.gahvilacore.Music.engine.model;

import java.io.File;

/**
 * Complete metadata model for NBS songs.
 */
public class SongMetadata {
    private String title = "";
    private String author = "";
    private String originalAuthor = "";
    private String description = "";
    private boolean autoSave = false;
    private byte autoSaveDuration = 10;
    private byte timeSignature = 4;
    private int minutesSpent = 0;
    private int leftClicks = 0;
    private int rightClicks = 0;
    private int noteBlocksAdded = 0;
    private int noteBlocksRemoved = 0;
    private String originalMidiFileName = "";
    private boolean loop = false;
    private byte loopMaxCount = 0;
    private short loopStartTick = 0;
    private File sourceFile = null;
    private long fileTime = -1L;

    public SongMetadata() {}

    public SongMetadata(SongMetadata other) {
        if (other != null) {
            this.title = other.title;
            this.author = other.author;
            this.originalAuthor = other.originalAuthor;
            this.description = other.description;
            this.autoSave = other.autoSave;
            this.autoSaveDuration = other.autoSaveDuration;
            this.timeSignature = other.timeSignature;
            this.minutesSpent = other.minutesSpent;
            this.leftClicks = other.leftClicks;
            this.rightClicks = other.rightClicks;
            this.noteBlocksAdded = other.noteBlocksAdded;
            this.noteBlocksRemoved = other.noteBlocksRemoved;
            this.originalMidiFileName = other.originalMidiFileName;
            this.loop = other.loop;
            this.loopMaxCount = other.loopMaxCount;
            this.loopStartTick = other.loopStartTick;
            this.sourceFile = other.sourceFile;
            this.fileTime = other.fileTime;
        }
    }

    public String getTitle() {
        return title != null ? title : "";
    }

    public SongMetadata setTitle(String title) {
        this.title = title != null ? title : "";
        return this;
    }

    public String getAuthor() {
        return author != null ? author : "";
    }

    public SongMetadata setAuthor(String author) {
        this.author = author != null ? author : "";
        return this;
    }

    public String getOriginalAuthor() {
        return originalAuthor != null ? originalAuthor : "";
    }

    public SongMetadata setOriginalAuthor(String originalAuthor) {
        this.originalAuthor = originalAuthor != null ? originalAuthor : "";
        return this;
    }

    public String getDescription() {
        return description != null ? description : "";
    }

    public SongMetadata setDescription(String description) {
        this.description = description != null ? description : "";
        return this;
    }

    public boolean isAutoSave() {
        return autoSave;
    }

    public SongMetadata setAutoSave(boolean autoSave) {
        this.autoSave = autoSave;
        return this;
    }

    public byte getAutoSaveDuration() {
        return autoSaveDuration;
    }

    public SongMetadata setAutoSaveDuration(byte autoSaveDuration) {
        this.autoSaveDuration = autoSaveDuration;
        return this;
    }

    public byte getTimeSignature() {
        return timeSignature;
    }

    public SongMetadata setTimeSignature(byte timeSignature) {
        this.timeSignature = timeSignature;
        return this;
    }

    public int getMinutesSpent() {
        return minutesSpent;
    }

    public SongMetadata setMinutesSpent(int minutesSpent) {
        this.minutesSpent = minutesSpent;
        return this;
    }

    public int getLeftClicks() {
        return leftClicks;
    }

    public SongMetadata setLeftClicks(int leftClicks) {
        this.leftClicks = leftClicks;
        return this;
    }

    public int getRightClicks() {
        return rightClicks;
    }

    public SongMetadata setRightClicks(int rightClicks) {
        this.rightClicks = rightClicks;
        return this;
    }

    public int getNoteBlocksAdded() {
        return noteBlocksAdded;
    }

    public SongMetadata setNoteBlocksAdded(int noteBlocksAdded) {
        this.noteBlocksAdded = noteBlocksAdded;
        return this;
    }

    public int getNoteBlocksRemoved() {
        return noteBlocksRemoved;
    }

    public SongMetadata setNoteBlocksRemoved(int noteBlocksRemoved) {
        this.noteBlocksRemoved = noteBlocksRemoved;
        return this;
    }

    public String getOriginalMidiFileName() {
        return originalMidiFileName != null ? originalMidiFileName : "";
    }

    public SongMetadata setOriginalMidiFileName(String originalMidiFileName) {
        this.originalMidiFileName = originalMidiFileName != null ? originalMidiFileName : "";
        return this;
    }

    public boolean isLoop() {
        return loop;
    }

    public SongMetadata setLoop(boolean loop) {
        this.loop = loop;
        return this;
    }

    public byte getLoopMaxCount() {
        return loopMaxCount;
    }

    public SongMetadata setLoopMaxCount(byte loopMaxCount) {
        this.loopMaxCount = loopMaxCount;
        return this;
    }

    public short getLoopStartTick() {
        return loopStartTick;
    }

    public SongMetadata setLoopStartTick(short loopStartTick) {
        this.loopStartTick = loopStartTick;
        return this;
    }

    public File getSourceFile() {
        return sourceFile;
    }

    public SongMetadata setSourceFile(File sourceFile) {
        this.sourceFile = sourceFile;
        return this;
    }

    public long getFileTime() {
        if (fileTime != -1L) {
            return fileTime;
        }
        if (sourceFile != null && sourceFile.exists()) {
            try {
                java.nio.file.attribute.BasicFileAttributes attr =
                        java.nio.file.Files.readAttributes(sourceFile.toPath(), java.nio.file.attribute.BasicFileAttributes.class);
                long cMillis = attr.creationTime() != null ? attr.creationTime().toMillis() : 0L;
                long mMillis = attr.lastModifiedTime() != null ? attr.lastModifiedTime().toMillis() : 0L;
                this.fileTime = Math.max(cMillis, mMillis);
                return this.fileTime;
            } catch (Exception e) {
                this.fileTime = sourceFile.lastModified();
                return this.fileTime;
            }
        }
        return 0L;
    }

    public SongMetadata setFileTime(long fileTime) {
        this.fileTime = fileTime;
        return this;
    }
}
