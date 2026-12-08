package local.xhs.dataprobe;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.FileVisitResult;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.UUID;

/** Source files are read with file I/O only; SQLite is opened on this private copy. */
public final class Snapshot implements AutoCloseable {
    public interface Check { void run()throws IOException; }
    public final File database;
    public final long bytes, sourceSize, sourceModified, walSize, walModified, changeCounter;
    private final File directory, snapshotsRoot;

    private Snapshot(File database, File directory, File snapshotsRoot, Stamp main, Stamp wal) {
        this.database = database; this.directory = directory; this.snapshotsRoot = snapshotsRoot;
        this.sourceSize = main.size; this.sourceModified = main.modified;
        this.walSize = wal.size; this.walModified = wal.modified; this.bytes = main.size + wal.size;
        this.changeCounter = main.head.length >= 28 ? ((main.head[24]&255L)<<24) | ((main.head[25]&255L)<<16) |
            ((main.head[26]&255L)<<8) | (main.head[27]&255L) : -1;
    }

    public static boolean inside(File file, File base) throws IOException {
        return file.getCanonicalPath().startsWith(base.getCanonicalPath() + File.separator);
    }

    public static Snapshot capture(File source, File base, File work, long limit) throws Exception {
        return capture(source,base,work,limit,()->{});
    }
    public static Snapshot capture(File source,File base,File work,Check check)throws Exception {
        return capture(source,base,work,-1,check);
    }
    private static Snapshot capture(File source,File base,File work,long limit,Check check)throws Exception {
        File main = source.getCanonicalFile(), wal = new File(source.getPath()+"-wal").getCanonicalFile();
        if (!inside(main, base) || !inside(wal, base)) throw new IOException("source-outside-package");
        File root = new File(work, "snapshots").getCanonicalFile();
        if (inside(root, base) || root.equals(base.getCanonicalFile())) throw new IOException("workspace-is-source");
        if (!root.mkdirs() && !root.isDirectory()) throw new IOException("snapshot-directory-unavailable");
        IOException failure = null;
        for (int attempt=0; attempt<2; attempt++) {
            File dir = new File(root, "scan-"+UUID.randomUUID()).getCanonicalFile();
            if (!dir.mkdir()) throw new IOException("snapshot-directory-unavailable");
            dir.setReadable(false,false); dir.setWritable(false,false); dir.setExecutable(false,false);
            dir.setReadable(true,true); dir.setWritable(true,true); dir.setExecutable(true,true);
            try {
                Stamp before = Stamp.read(main), beforeWal = Stamp.read(wal);
                check.run();
                if (before.size < 16 || limit>=0&&before.size + beforeWal.size > limit) throw new IOException("snapshot-byte-limit");
                long free = work.getUsableSpace();
                if (free > 0 && free < before.size+beforeWal.size) throw new IOException("insufficient-private-space");
                File copy = new File(dir,"database.db");
                copyBounded(main,copy,before.size,check);
                if (beforeWal.exists) copyBounded(wal,new File(dir,"database.db-wal"),beforeWal.size,check);
                Stamp after = Stamp.read(main), afterWal = Stamp.read(wal);
                if (!before.same(after) || !beforeWal.same(afterWal)) throw new IOException("source-changing-during-snapshot");
                return new Snapshot(copy,dir,root,before,beforeWal);
            } catch (IOException error) {
                failure=error; removePrivate(dir,root);
                if (!"source-changing-during-snapshot".equals(error.getMessage())) throw error;
            }
        }
        throw failure;
    }

    public static void removePrivate(File directory, File root) throws IOException {
        if (!inside(directory,root) || directory.equals(root.getCanonicalFile())) throw new IOException("invalid-cleanup-target");
        if (!directory.exists()) return;
        Files.walkFileTree(directory.toPath(),new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs) throws IOException { Files.delete(file);return FileVisitResult.CONTINUE; }
            @Override public FileVisitResult postVisitDirectory(Path dir,IOException error) throws IOException { if(error!=null)throw error;Files.delete(dir);return FileVisitResult.CONTINUE; }
        });
    }

    @Override public void close() throws IOException { removePrivate(directory,snapshotsRoot); }

    private static void copyBounded(File source,File target,long expected,Check check)throws IOException {
        // A growing WAL must not exhaust storage while Files.copy waits for EOF.
        try(InputStream input=Files.newInputStream(source.toPath(),java.nio.file.StandardOpenOption.READ,java.nio.file.LinkOption.NOFOLLOW_LINKS);
            OutputStream output=Files.newOutputStream(target.toPath(),java.nio.file.StandardOpenOption.CREATE_NEW)) {
            byte[] buffer=new byte[65536];long left=expected;
            while(left>0){check.run();int count=input.read(buffer,0,(int)Math.min(left,buffer.length));if(count<0)throw new IOException("source-changing-during-snapshot");output.write(buffer,0,count);left-=count;}
            if(input.read()!=-1)throw new IOException("source-changing-during-snapshot");
        }
    }

    private static final class Stamp {
        boolean exists; long size,modified; byte[] head,tail;
        static Stamp read(File file) throws IOException {
            Stamp value=new Stamp();value.exists=file.isFile();value.size=value.exists?file.length():0;
            value.modified=value.exists?file.lastModified():0;value.head=new byte[0];value.tail=new byte[0];
            if(value.exists)try(java.nio.channels.SeekableByteChannel input=Files.newByteChannel(file.toPath(),
                java.nio.file.StandardOpenOption.READ,java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                value.head=new byte[(int)Math.min(100,value.size)];readFully(input,value.head);
                value.tail=new byte[(int)Math.min(100,value.size)];input.position(value.size-value.tail.length);readFully(input,value.tail);
            }
            return value;
        }
        static void readFully(java.nio.channels.SeekableByteChannel input,byte[] bytes)throws IOException {
            java.nio.ByteBuffer buffer=java.nio.ByteBuffer.wrap(bytes);while(buffer.hasRemaining())if(input.read(buffer)<0)throw new IOException("source-changing-during-snapshot");
        }
        boolean same(Stamp other) {return exists==other.exists&&size==other.size&&modified==other.modified&&Arrays.equals(head,other.head)&&Arrays.equals(tail,other.tail);}
    }
}
