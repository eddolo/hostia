package local.hostia.hub;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.regex.Pattern;

/** A single bounded walk of the user's selected document tree. */
final class CameraScan {
    private static final Pattern IMAGE=Pattern.compile("(?i).+\\.(jpe?g|webp|png)");
    static final int LIMIT=20000,DEPTH=8;
    static final class Item {
        final String id,name;
        final boolean directory;
        final long length,modified;
        Item(String id,String name,boolean directory,long length,long modified){
            this.id=id;this.name=name;this.directory=directory;this.length=length;this.modified=modified;
        }
    }
    interface Visitor { boolean visit(Item item); }
    interface Source {
        boolean active();
        void list(String folder,Visitor visitor)throws IOException;
        String copy(Item photo)throws IOException,InterruptedException;
    }
    private final Source source;
    private final boolean nested;
    private final HashSet<String> folders=new HashSet<>();
    int visited,saved,skipped;
    String message;
    CameraScan(Source source,boolean nested){this.source=source;this.nested=nested;}
    private boolean active(){return message==null&&source.active();}
    void run(String root)throws IOException,InterruptedException{
        walk(root,0);
    }
    private void walk(String folder,int depth)throws IOException,InterruptedException{
        if(!active())return;
        if(depth>DEPTH||!folders.add(folder)){skipped++;return;}
        // Don't import a single image until the whole directory has been
        // enumerated. A .nomedia marker may be the last row from the provider.
        ArrayList<Item> children=new ArrayList<>();
        boolean[] hidden={false};
        try{
            source.list(folder,item->{
                if(!active())return false;
                if(++visited>LIMIT){
                    message="Scan limited to 20,000 entries. Choose a smaller folder.";
                    return false;
                }
                if(".nomedia".equalsIgnoreCase(item.name)){hidden[0]=true;return false;}
                if(item.id==null||item.name==null||item.name.startsWith(".")){skipped++;return true;}
                if(item.directory){
                    if(nested)children.add(item);
                }else if(IMAGE.matcher(item.name).matches()){
                    if(item.length<=0||item.length>33554432||item.name.getBytes(StandardCharsets.UTF_8).length>200)skipped++;
                    else children.add(item);
                }
                return true;
            });
        }catch(IOException|SecurityException e){
            if(depth==0)throw e;
            skipped++;return;
        }
        if(hidden[0]){
            skipped++;
            if(depth==0)message="Folder marked .nomedia. Choose a different folder.";
            return;
        }
        for(Item item:children){
            if(!active())return;
            if(item.directory){walk(item.id,depth+1);continue;}
            switch(source.copy(item)){
                case "SAVED":saved++;break;
                case "DUPLICATE":break;
                case "SKIP":skipped++;break;
                case "FULL":message="Storage limit reached. Check Drive and Files.";return;
                case "SHARED":message="Paused. Remove sharing on Phone camera in Drive.";return;
                case "SETUP":message="Finish owner setup in the dashboard first.";return;
                default:message="Import failed. Check hub storage.";return;
            }
        }
    }
}
