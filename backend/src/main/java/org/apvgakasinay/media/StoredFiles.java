package org.apvgakasinay.media;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A private directory of the storage service, holding the files of one kind of picture under
 * random keys: payment evidence in one, the photos of the team in another. A file is stored
 * under a key that is derived from nothing: not the record it belongs to, not the person, not
 * the file. No file-system path ever leaves this class; callers hold keys only.
 *
 * <p>It also knows, with certainty, which entries of the directory it wrote itself, and keeps a
 * holding area for files that are to be removed after a while ({@link GuardedSweep}).
 */
public class StoredFiles {

    /** Where a file is kept before it is deleted for good, inside the private directory. */
    public static final String HOLDING_AREA = "held";
    private static final Pattern LEVEL = Pattern.compile("[0-9a-f]{2}");
    private static final Pattern STORED = Pattern.compile("([0-9a-f]{2})/\\1[0-9a-f]{38}\\.(jpg|png)");
    private static final Pattern PARTIAL = Pattern.compile("[0-9a-f]{2}/incoming-[0-9]+\\.part");
    private static final Pattern DAY = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Logger LOG = LoggerFactory.getLogger(StoredFiles.class);

    private final Path root;
    /** Keys of files whose row is not committed yet, and of partial files being written: this process's own work in progress. */
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    /** @param root the directory, or null when none is configured: nothing can then be stored */
    public StoredFiles(Path root) {
        this.root = root;
    }

    public boolean available() {
        return root != null;
    }

    /** A new random key: two levels, 160 random bits, and the extension of the format. */
    public static String newKey(String format) {
        byte[] random = new byte[20];
        RANDOM.nextBytes(random);
        String name = HexFormat.of().formatHex(random);
        return name.substring(0, 2) + "/" + name + (format.equals("jpeg") ? ".jpg" : ".png");
    }

    /** Writes the file completely, then gives it its name: a reader never sees part of one. */
    public void write(String key, byte[] bytes) {
        Path target = path(key);
        try {
            createPrivately(target.getParent());
            Path partial = Files.createTempFile(target.getParent(), "incoming-", ".part");
            String partialKey = target.getParent().getFileName() + "/" + partial.getFileName();
            inFlight.add(partialKey);
            try {
                Files.write(partial, bytes);
                Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(partial);
                inFlight.remove(partialKey);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("a screenshot could not be stored", failure);
        }
    }

    /**
     * The stored file, or empty when it is not there. A file that is a link, or lies under a
     * two-character directory that is one, is never read: it is answered as missing, with one
     * warning line. Reading through a link would serve whatever the link points at.
     */
    public Optional<byte[]> read(String key) {
        Path file = path(key);
        if (!throughNoLink(file)) {
            LOG.warn("A stored file is a link, or lies under one, and was not read: the storage service never follows a link");
            return Optional.empty();
        }
        try (java.io.InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.of(in.readAllBytes());
        } catch (NoSuchFileException gone) {
            return Optional.empty();
        } catch (IOException failure) {
            throw new UncheckedIOException("a screenshot could not be read", failure);
        }
    }

    /** True when a file is stored under this key, in its place (not in the holding area), and not through a link. */
    public boolean exists(String key) {
        Path file = path(key);
        return realOrAbsent(file.getParent()) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
    }

    /** True when the place of a file goes through no link: its directory is a real one, and the file, if any, is not a link. */
    private static boolean throughNoLink(Path file) {
        return realOrAbsent(file.getParent()) && !Files.isSymbolicLink(file);
    }

    /**
     * Deletes the stored file. Deleting one that is already gone is not an error. A link in its
     * place is removed itself, never what it points at; under a two-character directory that is
     * a link nothing is deleted, with one warning line.
     */
    public void delete(String key) {
        Path file = path(key);
        if (!realOrAbsent(file.getParent())) {
            LOG.warn("A stored file lies under a link and was not deleted: the storage service never follows a link");
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException failure) {
            throw new UncheckedIOException("a screenshot could not be deleted", failure);
        }
    }

    /** One file in the holding area: the day it was put there, and the key it had and will have again if it is put back. */
    public record Held(LocalDate since, String key) {
    }

    /**
     * What the evidence directory holds, as far as this class can say with certainty.
     *
     * @param stored     how many files are stored screenshots by their place and their name, of any age
     * @param storedOld  the keys of those last written before the instant asked for, and not being attached right now
     * @param partialOld the keys of partial files of {@link #write} last written before that instant, and not being written right now
     * @param held       the files in the holding area
     * @param foreign    how many entries this class did not write: they are never touched
     */
    public record Inventory(int stored, List<String> storedOld, List<String> partialOld, List<Held> held, int foreign) {
    }

    /** Says that a file with this key is about to be written for a row that is not committed yet. Ended by {@link #attached}. */
    public void attaching(String key) {
        inFlight.add(key);
    }

    /** The row of this key is committed, or will never be: the file is from now on judged by the database alone. */
    public void attached(String key) {
        inFlight.remove(key);
    }

    /**
     * Lists the directory. Only what this class itself puts there is recognised, by place and
     * by name together:
     *
     * <ul>
     * <li>a stored screenshot: a regular file one level down, in a directory named by the first
     *     two characters of its own name, the name being 40 hexadecimal digits and
     *     {@code .jpg} or {@code .png} ({@link #newKey});
     * <li>a partial file of {@link #write}, in such a directory;
     * <li>the holding area, {@code held/<day>/<key>}, whose files have the same names.
     * </ul>
     *
     * <p>Everything else is counted as foreign and left alone: a file at the top, a file with
     * another name, a directory this class does not make, a symbolic link. Nothing is followed.
     */
    public Inventory inventory(Instant before) {
        List<String> storedOld = new ArrayList<>();
        List<String> partialOld = new ArrayList<>();
        List<Held> held = new ArrayList<>();
        int stored = 0;
        int foreign = 0;
        if (root == null || !Files.isDirectory(root)) {
            return new Inventory(0, storedOld, partialOld, held, 0);
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(root)) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                boolean directory = Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS);
                if (directory && LEVEL.matcher(name).matches()) {
                    try (DirectoryStream<Path> files = Files.newDirectoryStream(entry)) {
                        for (Path file : files) {
                            String key = name + "/" + file.getFileName();
                            boolean regular = Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
                            if (regular && STORED.matcher(key).matches()) {
                                stored++;
                                if (!inFlight.contains(key) && writtenBefore(file, before)) {
                                    storedOld.add(key);
                                }
                            } else if (regular && PARTIAL.matcher(key).matches()) {
                                if (!inFlight.contains(key) && writtenBefore(file, before)) {
                                    partialOld.add(key);
                                }
                            } else {
                                foreign++;
                            }
                        }
                    }
                } else if (directory && name.equals(HOLDING_AREA)) {
                    foreign += listHeld(entry, held);
                } else {
                    foreign++;
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("the evidence directory could not be listed", failure);
        }
        return new Inventory(stored, storedOld, partialOld, held, foreign);
    }

    /** Adds the files of the holding area to the list, and returns how many of its entries are not such files. */
    private static int listHeld(Path area, List<Held> held) throws IOException {
        int foreign = 0;
        try (DirectoryStream<Path> days = Files.newDirectoryStream(area)) {
            for (Path day : days) {
                LocalDate since = day(day.getFileName().toString());
                if (since == null || !Files.isDirectory(day, LinkOption.NOFOLLOW_LINKS)) {
                    foreign++;
                    continue;
                }
                try (DirectoryStream<Path> levels = Files.newDirectoryStream(day)) {
                    for (Path level : levels) {
                        String name = level.getFileName().toString();
                        if (!LEVEL.matcher(name).matches() || !Files.isDirectory(level, LinkOption.NOFOLLOW_LINKS)) {
                            foreign++;
                            continue;
                        }
                        try (DirectoryStream<Path> files = Files.newDirectoryStream(level)) {
                            for (Path file : files) {
                                String key = name + "/" + file.getFileName();
                                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && STORED.matcher(key).matches()) {
                                    held.add(new Held(since, key));
                                } else {
                                    foreign++;
                                }
                            }
                        }
                    }
                }
            }
        }
        return foreign;
    }

    private static LocalDate day(String name) {
        try {
            return DAY.matcher(name).matches() ? LocalDate.parse(name) : null;
        } catch (DateTimeParseException notADay) {
            return null;
        }
    }

    private static boolean writtenBefore(Path file, Instant instant) throws IOException {
        return Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(instant);
    }

    /**
     * Why files could not be held today without going through a link, or null when they can:
     * the holding area, its directory for the day and the directories the keys need there are
     * each a real directory inside this one, or do not exist yet. Nothing is ever moved, written
     * or put back through a link: a file moved through one would land where nothing brings it
     * back.
     */
    public String holdingAreaProblem(LocalDate day, Collection<String> keys) {
        if (root == null) {
            return null;
        }
        Path area = root.resolve(HOLDING_AREA);
        if (!realOrAbsent(area)) {
            return "the holding area is not a real directory inside this directory (it is a link or a file)";
        }
        Path ofTheDay = area.resolve(day.toString());
        if (!realOrAbsent(ofTheDay)) {
            return "the holding area's directory for " + day + " is not a real directory (it is a link or a file)";
        }
        for (String key : keys) {
            Path level = ofTheDay.resolve(key.substring(0, 2));
            if (!realOrAbsent(level)) {
                return "a directory of the holding area for " + day + " is not a real directory (it is a link or a file)";
            }
        }
        return null;
    }

    /** True when the path does not exist, or is a directory and not a link. */
    private static boolean realOrAbsent(Path directory) {
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            return true;
        }
        return Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(directory);
    }

    /**
     * Moves a stored file to the holding area, under the day given. It stays inside the private
     * directory, under the name it had, and is no longer read as a screenshot. Never through a
     * link ({@link #holdingAreaProblem}).
     */
    public void hold(String key, LocalDate day) {
        Path target = heldPath(new Held(day, key));
        if (holdingAreaProblem(day, List.of(key)) != null) {
            throw new IllegalStateException("a file is never moved through a link");
        }
        try {
            createPrivately(target.getParent());
            Files.move(path(key), target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new UncheckedIOException("a file could not be moved to the holding area", failure);
        }
    }

    /**
     * Moves a held file back to its place. False, and nothing moved, when a file is already there,
     * or when its place is under a link instead of a real directory.
     */
    public boolean putBack(Held held) {
        Path target = path(held.key());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) || !realOrAbsent(target.getParent())) {
            return false;
        }
        try {
            createPrivately(target.getParent());
            Files.move(heldPath(held), target, StandardCopyOption.ATOMIC_MOVE);
            tidy(held);
            return true;
        } catch (IOException failure) {
            throw new UncheckedIOException("a held file could not be put back", failure);
        }
    }

    /** Deletes a held file for good. */
    public void deleteHeld(Held held) {
        try {
            Files.deleteIfExists(heldPath(held));
            tidy(held);
        } catch (IOException failure) {
            throw new UncheckedIOException("a held file could not be deleted", failure);
        }
    }

    /** Removes the directories of a held file once they are empty. A directory that still holds something stays. */
    private void tidy(Held held) {
        Path level = heldPath(held).getParent();
        for (Path directory : List.of(level, level.getParent())) {
            try {
                Files.delete(directory);
            } catch (IOException notEmptyOrGone) {
                return;
            }
        }
    }

    private Path heldPath(Held held) {
        if (!STORED.matcher(held.key()).matches()) {
            throw new IllegalStateException("only a stored file is held");
        }
        return root.resolve(HOLDING_AREA).resolve(held.since().toString()).resolve(held.key());
    }

    private Path path(String key) {
        if (root == null) {
            throw new IllegalStateException("no evidence directory is configured");
        }
        Path resolved = root.resolve(key).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalStateException("a storage key cannot leave the evidence directory");
        }
        return resolved;
    }

    /** Makes the directory when it is missing. One that exists must be a real directory: never a link, never followed. */
    private static void createPrivately(Path directory) throws IOException {
        if (Files.isSymbolicLink(directory)) {
            throw new IOException("a directory of the storage service is a link, and is never followed");
        }
        if (Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (UnsupportedOperationException notPosix) {
            Files.createDirectories(directory);
        }
    }
}
