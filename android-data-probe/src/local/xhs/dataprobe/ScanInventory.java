package local.xhs.dataprobe;

import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/** Enumerate all matching source files; filtering does not impose a file-count quota. */
public final class ScanInventory {
    public interface Check { void run()throws Exception; }
    private final File base;
    private final Check check;
    private final TreeMap<String,File> selected=new TreeMap<>(Comparator.comparingInt(ScanScope::priority).thenComparing(Comparator.naturalOrder()));
    private int entries,selectedFiles,ignored,unreadable,symlinks;
    private boolean used;

    public ScanInventory(File base,Check check)throws Exception {
        if(check==null)throw new IllegalArgumentException("missing-inventory-cancellation-check");
        this.base=base.getCanonicalFile();this.check=check;
    }
    public void scan()throws Exception {
        if(used)throw new IllegalStateException("inventory-already-used");used=true;
        collect(new File(base,"databases"),-1,false);
        collect(new File(base,"files/mmkv"),0,true);
    }
    public List<File> files(){return new ArrayList<>(selected.values());}
    public boolean incomplete(){return unreadable>0;}
    public JSONObject summary()throws Exception {
        return new JSONObject().put("entriesVisited",entries).put("selectedSourceFiles",selectedFiles).put("queuedSourceFiles",selected.size())
            .put("ignoredFiles",ignored).put("symlinksSkipped",symlinks).put("unreadablePaths",unreadable)
            .put("fileLimit",JSONObject.NULL).put("entryLimit",JSONObject.NULL).put("fileLimitReached",false)
            .put("entryLimitReached",false);
    }
    private void collect(File directory,int depth,boolean mmkv)throws Exception {
        check.run();
        if(Files.isSymbolicLink(directory.toPath())){symlinks++;return;}
        if(!directory.exists())return;
        if(!Snapshot.inside(directory,base)||!directory.isDirectory()){unreadable++;return;}
        DirectoryStream<Path> stream;
        try{stream=Files.newDirectoryStream(directory.toPath());}catch(IOException error){unreadable++;return;}
        try {
            for(Path path:stream) {
                check.run();
                entries++;
                BasicFileAttributes attrs;
                try{attrs=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);}
                catch(IOException error){unreadable++;continue;}
                if(attrs.isSymbolicLink()){symlinks++;continue;}
                String name=path.getFileName().toString();
                if(attrs.isDirectory()) {
                    if(depth!=0&&!ScanScope.sensitive(name))collect(path.toFile(),depth<0?-1:depth-1,mmkv);
                    continue;
                }
                if(!attrs.isRegularFile()||attrs.size()<16||!(mmkv?ScanScope.selectedMmkv(name):ScanScope.selectedDatabase(name))){ignored++;continue;}
                File file;
                try{file=path.toFile().getCanonicalFile();if(!Snapshot.inside(file,base)){symlinks++;continue;}}
                catch(IOException error){unreadable++;continue;}
                String relative=base.toPath().relativize(file.toPath()).toString().replace('\\','/');
                selectedFiles++;selected.put(relative,file);
            }
        }catch(java.nio.file.DirectoryIteratorException error){unreadable++;}
        finally{try{stream.close();}catch(IOException error){unreadable++;}}
    }
}
