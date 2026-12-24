package local.hostia.tv;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.widget.*;
import java.io.*;
import java.net.URL;
import java.util.Arrays;
import javax.net.ssl.HttpsURLConnection;

// Only the system installer receives a read grant for this one private file.
public final class Updates extends ContentProvider {
    private static final Uri APK=Uri.parse("content://local.hostia.tv.updates/tv.apk");
    private static final String MIME="application/vnd.android.package-archive";
    private static File file(Context c){return new File(c.getCacheDir(),"tv.apk");}
    public boolean onCreate(){return true;}
    public String getType(Uri u){return APK.equals(u)?MIME:null;}
    public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
        if(!APK.equals(u)||!"r".equals(mode))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(getContext()),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri u,String[] p,String s,String[] a,String o){return null;}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}

    private static synchronized boolean fetch(Context c)throws Exception{
        File temp=File.createTempFile("hostia-", ".apk",c.getCacheDir());
        HttpsURLConnection conn=(HttpsURLConnection)new URL("https://eddolo.github.io/hostia/tv.apk").openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setConnectTimeout(8000);conn.setReadTimeout(10000);
        try{
            if(conn.getResponseCode()!=200)throw new IOException();
            try(InputStream in=conn.getInputStream();OutputStream out=new FileOutputStream(temp)){
                byte[] buf=new byte[16384];int total=0,n;
                while((n=in.read(buf))!=-1){
                    if((total+=n)>8388608)throw new IOException();
                    out.write(buf,0,n);
                }
            }
            PackageManager pm=c.getPackageManager();
            PackageInfo current=pm.getPackageInfo(c.getPackageName(),PackageManager.GET_SIGNATURES);
            PackageInfo next=pm.getPackageArchiveInfo(temp.getPath(),PackageManager.GET_SIGNATURES);
            if(next==null||!current.packageName.equals(next.packageName)||current.signatures==null||
               current.signatures.length!=1||!Arrays.equals(current.signatures,next.signatures))
                throw new SecurityException();
            if(next.versionCode<=current.versionCode)return false;
            if(!temp.renameTo(file(c)))throw new IOException();
            return true;
        }finally{conn.disconnect();temp.delete();}
    }

    static final class Check {
        private final Activity a;
        private final SharedPreferences prefs;
        private TextView button;
        private boolean busy,ready,waiting,manual,small;
        Check(Activity activity){
            a=activity;prefs=a.getSharedPreferences("tv-updates",Context.MODE_PRIVATE);
            ready=file(a).isFile()&&prefs.getInt("base",-1)==version();
        }
        private int version(){
            try{return a.getPackageManager().getPackageInfo(a.getPackageName(),0).versionCode;}
            catch(Exception e){return -2;}
        }
        void attach(TextView view){attach(view,false);}
        void attach(TextView view,boolean compact){button=view;small=compact;label();}
        private void label(){button.setText(ready?(small?"Update":"Update Hostia TV"):busy?"Checking…":small?"Updates":"Check for updates");}
        private void say(String s){Toast.makeText(a,s,Toast.LENGTH_LONG).show();}
        void start(boolean tapped){
            if(ready)return;
            manual|=tapped;
            if(busy)return;
            long elapsed=System.currentTimeMillis()-prefs.getLong("checked",0);
            if(!manual&&elapsed>=0&&elapsed<86400000L)return;
            busy=true;label();
            new Thread(()->{
                try{
                    boolean found=fetch(a);
                    a.runOnUiThread(()->finish(found,null));
                }catch(Exception e){
                    a.runOnUiThread(()->finish(false,e instanceof SecurityException?
                        "Update rejected. Package or signer did not match.":"Could not check for updates. Check Internet access and try again."));
                }
            },"TV update").start();
        }
        private void finish(boolean found,String error){
            if(a.isDestroyed()||a.isFinishing())return;
            ready=found;busy=false;label();
            if(error==null)prefs.edit().putLong("checked",System.currentTimeMillis()).putInt("base",ready?version():-1).apply();
            if(found)say("An update is ready. Choose Update in the library or Update Hostia TV on the sign-in screen.");
            else if(manual)say(error==null?"Hostia TV is up to date.":error);
            manual=false;
        }
        void click(){
            if(!ready||!file(a).isFile()){ready=false;start(true);return;}
            try{
                if(Build.VERSION.SDK_INT>=26&&!a.getPackageManager().canRequestPackageInstalls()){
                    new AlertDialog.Builder(a).setTitle("Allow Hostia TV to update")
                        .setMessage("Enable Hostia TV under Install unknown apps, then press Back. You can turn it off again after updating.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Settings",(d,i)->{
                            try{
                                waiting=true;
                                a.startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES",Uri.parse("package:"+a.getPackageName())));
                            }catch(RuntimeException e){waiting=false;fallback();}
                        }).show();
                    return;
                }
                a.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(APK,MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            }catch(RuntimeException e){fallback();}
        }
        void resume(){
            if(!waiting)return;
            waiting=false;
            if(Build.VERSION.SDK_INT>=26&&a.getPackageManager().canRequestPackageInstalls())click();
            else fallback();
        }
        private void fallback(){say("Use Downloader to open eddolo.github.io/hostia/tv.apk and choose Update. Keep Hostia TV installed.");}
    }
}
