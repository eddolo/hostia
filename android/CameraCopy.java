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
    private static volatile int generation;
    private static volatile boolean checking,requested;
    private static String status="Off",lastScan="";
    final Context context;
    final DataOutputStream out;
    final BlockingQueue<String> replies=new LinkedBlockingQueue<>();
    private volatile boolean stopped;
    private final Thread worker;
    private final LinkedHashMap<String,String> seen=new LinkedHashMap<>();
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("camera",0);}
    static String folder(Context c){return prefs(c).getString("folder","");}
    static boolean nested(Context c){return prefs(c).getBoolean("nested",false);}
    static synchronized String summary(){
        return status+(lastScan.isEmpty()?"":"\n"+lastScan);
    }
    static boolean idle(){return !checking&&!requested;}
    static synchronized void scanNow(){
        if(!idle())return;
        requested=true;
        status="Scan requested…";
    }
    static synchronized void select(Context c,Uri next,boolean include){
        String old=folder(c);
        String value=next==null?"":next.toString();
        int read=Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if(next!=null)c.getContentResolver().takePersistableUriPermission(next,read);
        generation++;
        prefs(c).edit().putString("folder",value).putBoolean("nested",next!=null&&include).apply();
        checking=requested=false;
        lastScan="";
        status=next==null?"Off":"Waiting for the server scan";
        if(!old.isEmpty()&&!old.equals(value)){
            try{c.getContentResolver().releasePersistableUriPermission(Uri.parse(old),read);}catch(SecurityException ignored){}
        }
    }
    CameraCopy(Context c,OutputStream stream){
        context=c;out=new DataOutputStream(stream);
        synchronized(CameraCopy.class){
            generation++;
            status="Waiting for the server scan";lastScan="";
            checking=requested=false;
        }
        worker=new Thread(this::run,"Hostia camera import");
        worker.start();
    }
    void close(){stopped=true;worker.interrupt();}
    private void run(){
        int last=-1;
        while(!stopped){
            int current;
            String value;
            boolean include;
            synchronized(CameraCopy.class){
                if(stopped)return;
                current=generation;
                value=folder(context);include=nested(context);
                requested=false;
                if(!value.isEmpty()){checking=true;status="Checking selected folder…";}
            }
            if(last!=current){seen.clear();last=current;}
            if(!value.isEmpty()){
                String result,completed="";
                try{
                    Uri tree=Uri.parse(value);
                    CameraScan scan=new CameraScan(new Tree(tree,current),include);
                    scan.run(DocumentsContract.getTreeDocumentId(tree));
                    if(scan.message==null){
                        String time=android.text.format.DateFormat.getTimeFormat(context).format(new Date());
                        completed="Last scan "+time+" · "+scan.saved+" added · "+scan.skipped+" skipped";
                        result="Automatic backup on";
                    }else result=scan.message;
                }catch(InterruptedException e){return;}
                catch(Exception e){result="Could not read folder. Choose it again or check free space.";}
                synchronized(CameraCopy.class){
                    if(!stopped&&current==generation){
                        if(!completed.isEmpty())lastScan=completed;
                        status=result;checking=false;
                    }
                }
            }
            for(int i=0;i<60&&!stopped&&current==generation&&!requested;i++){
                try{Thread.sleep(1000);}catch(InterruptedException e){return;}
            }
        }
    }
    private final class Tree implements CameraScan.Source {
        final Uri tree;
        final int current;
        final ContentResolver resolver=context.getContentResolver();
        Tree(Uri tree,int current){this.tree=tree;this.current=current;}
        public boolean active(){return !stopped&&generation==current;}
        public void list(String folder,CameraScan.Visitor visitor)throws IOException{
            Uri list=DocumentsContract.buildChildDocumentsUriUsingTree(tree,folder);
            String[] columns={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED,Document.COLUMN_MIME_TYPE};
            try(Cursor rows=resolver.query(list,columns,null,null,null)){
                if(rows==null||rows.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING))throw new IOException();
                while(active()&&rows.moveToNext()){
                    if(!visitor.visit(new CameraScan.Item(rows.getString(0),rows.getString(1),
                        Document.MIME_TYPE_DIR.equals(rows.getString(4)),rows.getLong(2),rows.getLong(3))))break;
                }
            }
        }
        public String copy(CameraScan.Item item)throws IOException,InterruptedException{
            String version=item.modified+"/"+item.length;
            if(item.modified>0&&version.equals(seen.get(item.id)))return "DUPLICATE";
            Uri file=DocumentsContract.buildDocumentUriUsingTree(tree,item.id);
            byte[] data=new byte[(int)item.length];
            try(InputStream input=resolver.openInputStream(file)){
                if(input==null)return "SKIP";
                int pos=0;
                while(pos<data.length){
                    if(!active())return "SKIP";
                    int n=input.read(data,pos,Math.min(65536,data.length-pos));
                    if(n<=0)return "SKIP";
                    pos+=n;
                }
                if(input.read()!=-1)return "SKIP";
            }catch(IOException|SecurityException problem){return "SKIP";}
            if(!active())return "SKIP";
            // Once a frame begins, always finish it and consume the reply, even
            // if the user changes folders while the local hub is writing it.
            byte[] label=item.name.getBytes(StandardCharsets.UTF_8);
            out.writeShort(label.length);out.writeInt(data.length);out.write(label);out.write(data);out.flush();
            String reply=replies.take();
            if(item.modified>0&&("SAVED".equals(reply)||"DUPLICATE".equals(reply))){
                seen.put(item.id,version);
                if(seen.size()>CameraScan.LIMIT)seen.remove(seen.keySet().iterator().next());
            }
            return reply;
        }
    }
}
