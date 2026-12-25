package local.hostia.hub;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.util.Arrays;

public class HubService extends Service {
    static volatile String state="Stopped", claim="";
    static volatile boolean active;
    static byte[] pending;
    private Hosting.Power power;
    private volatile CameraCopy camera;
    private volatile boolean stopping;
    private volatile java.lang.Process child;
    public IBinder onBind(Intent i){return null;}

    public int onStartCommand(Intent in,int flags,int id){
        if(in==null || "stop".equals(in.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if(active)return START_NOT_STICKY;
        final byte[] secret=pending;
        pending=null;
        if(secret==null){stopSelf();return START_NOT_STICKY;}
        active=true;
        state="Starting…";
        NotificationManager nm=getSystemService(NotificationManager.class);
        if(Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(new NotificationChannel("server","Hub service",NotificationManager.IMPORTANCE_LOW));
        PendingIntent home=PendingIntent.getActivity(this,0,new Intent(this,Home.class),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,HubService.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder n=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,"server"):new Notification.Builder(this);
        startForeground(1,n.setContentTitle("Hostia hub").setContentText("Tap for server controls").setSmallIcon(R.drawable.hostia)
                .setContentIntent(home).setOngoing(true).addAction(android.R.drawable.ic_delete,"Stop hub",stop).build());
        nm.cancel(2);
        power=new Hosting.Power(this);
        new Thread(()->runServer(secret),"Hostia").start();
        return START_NOT_STICKY;
    }
    private void runServer(byte[] secret){
        String error="Server stopped. Check the unlock phrase and free space. Keep your app data.";
        try {
            ProcessBuilder pb=new ProcessBuilder(getApplicationInfo().nativeLibraryDir+"/libhostia.so");
            pb.environment().put("XDG_DATA_HOME",getFilesDir().getAbsolutePath());
            File cinema=new File(getFilesDir(),"Cinema");
            if(cinema.isDirectory()||cinema.mkdir())pb.environment().put("HOSTIA_MEDIA_DIR",cinema.getCanonicalPath());
            pb.environment().put("TMPDIR",getCacheDir().getAbsolutePath());
            child=pb.redirectErrorStream(true).start();
            if(stopping)return;
            OutputStream pipe=child.getOutputStream();
            pipe.write(secret);
            pipe.write(10);
            pipe.flush();
            Arrays.fill(secret,(byte)0);
            try(BufferedReader r=new BufferedReader(new InputStreamReader(child.getInputStream()))){
                String line;
                while((line=r.readLine())!=null && !stopping){
                    if(line.matches("READY [0-9a-f]{48}")){
                        claim=line.substring(6);
                        state="Running";
                        camera=new CameraCopy(this,pipe);
                    }else if(line.startsWith("IMPORT ") && camera!=null){
                        camera.replies.offer(line.substring(7));
                    }else if(line.contains("47831") && line.contains("port")){
                        error="Port 47831 is busy. Stop the other server.";
                    }
                }
            }
        }catch(IOException e){error="Cannot launch this build. Check device support and storage.";}
        finally {
            Arrays.fill(secret,(byte)0);
            if(camera!=null)camera.close();
            if(child!=null)child.destroy();
            if(!stopping){state=error;stopSelf();}
        }
    }
    public void onDestroy(){
        stopping=true;
        if(camera!=null)camera.close();
        if(power!=null)power.close();
        if(child!=null)child.destroy();
        claim="";
        active=false;
        if(state.equals("Running")||state.startsWith("Starting"))state="Stopped";
        stopForeground(true);
        super.onDestroy();
    }
}
