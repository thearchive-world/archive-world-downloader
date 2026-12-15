// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/**
 * A channel over a real one whose {@code tryLock} can answer as another program's lock or a failing call would. It
 * counts the releases of the locks it hands out and records whether the file it was given was still present when it
 * closed.
 */
public final class ScriptedLockChannel extends FileChannel {
    /** How {@code tryLock} answers. */
    public enum TryLockAnswer {
        REAL, HELD_ELSEWHERE, FAILS, FILE_MISSING
    }

    private final FileChannel real;
    private final Path file;
    private final TryLockAnswer tryLockAnswer;
    private int lockReleases;
    private boolean filePresentAtClose;

    public ScriptedLockChannel(FileChannel real, Path file, TryLockAnswer tryLockAnswer) {
        this.real = real;
        this.file = file;
        this.tryLockAnswer = tryLockAnswer;
    }

    public int lockReleases() {
        return lockReleases;
    }

    public boolean filePresentAtClose() {
        return filePresentAtClose;
    }

    @Override
    public FileLock lock(long position, long size, boolean shared) throws IOException {
        return new CountedLock(real.lock(position, size, shared));
    }

    @Override
    public @Nullable FileLock tryLock(long position, long size, boolean shared) throws IOException {
        if (tryLockAnswer == TryLockAnswer.HELD_ELSEWHERE) {
            return null;
        }
        if (tryLockAnswer == TryLockAnswer.FAILS) {
            throw new IOException("forced lock failure");
        }
        if (tryLockAnswer == TryLockAnswer.FILE_MISSING) {
            throw new NoSuchFileException(file.toString());
        }
        FileLock lock = real.tryLock(position, size, shared);
        return lock == null ? null : new CountedLock(lock);
    }

    @Override
    protected void implCloseChannel() throws IOException {
        filePresentAtClose = Files.exists(file);
        real.close();
    }

    @Override
    public int read(ByteBuffer destination) throws IOException {
        return real.read(destination);
    }

    @Override
    public long read(ByteBuffer[] destinations, int offset, int length) throws IOException {
        return real.read(destinations, offset, length);
    }

    @Override
    public int read(ByteBuffer destination, long position) throws IOException {
        return real.read(destination, position);
    }

    @Override
    public int write(ByteBuffer source) throws IOException {
        return real.write(source);
    }

    @Override
    public long write(ByteBuffer[] sources, int offset, int length) throws IOException {
        return real.write(sources, offset, length);
    }

    @Override
    public int write(ByteBuffer source, long position) throws IOException {
        return real.write(source, position);
    }

    @Override
    public long position() throws IOException {
        return real.position();
    }

    @Override
    public FileChannel position(long newPosition) throws IOException {
        real.position(newPosition);
        return this;
    }

    @Override
    public long size() throws IOException {
        return real.size();
    }

    @Override
    public FileChannel truncate(long size) throws IOException {
        real.truncate(size);
        return this;
    }

    @Override
    public void force(boolean metaData) throws IOException {
        real.force(metaData);
    }

    @Override
    public long transferTo(long position, long count, WritableByteChannel target) throws IOException {
        return real.transferTo(position, count, target);
    }

    @Override
    public long transferFrom(ReadableByteChannel source, long position, long count) throws IOException {
        return real.transferFrom(source, position, count);
    }

    @Override
    public MappedByteBuffer map(MapMode mode, long position, long size) throws IOException {
        return real.map(mode, position, size);
    }

    private final class CountedLock extends FileLock {
        private final FileLock held;

        CountedLock(FileLock held) {
            super(ScriptedLockChannel.this, held.position(), held.size(), held.isShared());
            this.held = held;
        }

        @Override
        public boolean isValid() {
            return held.isValid();
        }

        @Override
        public void release() throws IOException {
            lockReleases++;
            held.release();
        }
    }
}
