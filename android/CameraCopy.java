package local.hostia.hub;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.database.Cursor;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;

/** Reads only the selected folder. The service owns the private pipe to the local hub. */
final class CameraCopy {
    static volatile String status="Off";
    static volatile int generation;
    final Context context;
    final DataOutputStream out;
    final BlockingQueue<String> replies=new LinkedBlockingQueue<>();
    private volatile boolean stopped;
    private final Thread worker;
    private final HashSet<String> seen=new HashSet<>();
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("camera",0);}
    static String folder(Context c){return prefs(c).getString("folder","");}
    static void select(Context c,Uri next){
        String old=folder(c);
        String value=next==null?"":next.toString();
        int read=Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if(next!=null)c.getContentResolver().takePersistableUriPermission(next,read);
        prefs(c).edit().putString("folder",value).apply();
        generation++;
        status=next==null?"Off":"Waiting for the server scan";
        if(!old.isEmpty()&&!old.equals(value)){
            try{c.getContentResolver().releasePersistableUriPermission(Uri.parse(old),read);}catch(SecurityException ignored){}
        }
    }
    CameraCopy(Context c,OutputStream stream){
        context=c;out=new DataOutputStream(stream);
        worker=new Thread(this::run,"Hostia camera import");
        worker.start();
    }
    void close(){stopped=true;worker.interrupt();}
    private void run(){
        int last=-1;
        while(!stopped){
            int current=generation;
            String value=folder(context);
            if(last!=current){seen.clear();last=current;}
            if(!value.isEmpty()){
                try{String result=scan(Uri.parse(value),current);if(current==generation)status=result;}
                catch(InterruptedException e){return;}
                catch(Exception e){if(current==generation)status="Could not read folder. Choose it again or check free space.";}
            }
            for(int i=0;i<60 && !stopped && current==generation;i++){
                try{Thread.sleep(1000);}catch(InterruptedException e){return;}
            }
        }
    }
    private String scan(Uri tree,int current)throws Exception{
        ContentResolver resolver=context.getContentResolver();
        Uri list=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        String[] columns={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED,Document.COLUMN_MIME_TYPE};
        int saved=0,skipped=0;
        status="Checking selected folder…";
        try(Cursor rows=resolver.query(list,columns,null,null,null)){
            if(rows==null)throw new IOException();
            while(!stopped && generation==current && rows.moveToNext()){
                String name=rows.getString(1);
                if(name==null||!name.matches("(?i).+\\.(jpe?g|webp|png)")||Document.MIME_TYPE_DIR.equals(rows.getString(4)))continue;
                long length=rows.getLong(2),date=rows.getLong(3);
                String key=rows.getString(0)+"@"+date+"/"+length;
                if(date>0&&seen.contains(key))continue;
                byte[] label=name.getBytes(StandardCharsets.UTF_8);
                if(label.length>200||length<=0||length>33554432){skipped++;continue;}
                Uri file=DocumentsContract.buildDocumentUriUsingTree(tree,rows.getString(0));
                byte[] data=new byte[(int)length];
                try(InputStream input=resolver.openInputStream(file)){
                    if(input==null)throw new IOException();
                    new DataInputStream(input).readFully(data);
                    if(input.read()!=-1){skipped++;continue;}
                }catch(IOException problem){skipped++;continue;}
                if(stopped||generation!=current)break;
                out.writeShort(label.length);out.writeInt(data.length);out.write(label);out.write(data);out.flush();
                String reply=replies.take();
                switch(reply){
                    case "SAVED": saved++;break;
                    case "DUPLICATE": break;
                    case "FULL":return "Storage limit reached. Check Drive and Files.";
                    case "SHARED":return "Paused. Remove sharing on Phone camera in Drive.";
                    case "SETUP":return "Finish owner setup in the dashboard first.";
                    case "SKIP":skipped++;continue;
                    default:return "Import failed. Check hub storage.";
                }
                if(date>0)seen.add(key);
            }
        }
        return "Last scan · "+saved+" added · "+skipped+" skipped";
    }
}
