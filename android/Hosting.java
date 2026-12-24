package local.hostia.hub;

import android.app.*;
import android.content.*;
import android.os.*;
import android.content.pm.PackageManager;

public class Hosting extends BroadcastReceiver {
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("hosting",Context.MODE_PRIVATE);}
    static boolean enabled(Context c,String name){return prefs(c).getBoolean(name,false);}
    static void set(Context c,String name,boolean value){
        prefs(c).edit().putBoolean(name,value).apply();
        if(name.equals("remind")&&!value)c.getSystemService(NotificationManager.class).cancel(2);
    }

    @Override public void onReceive(Context c,Intent intent){
        if(!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())||!enabled(c,"remind")||HubService.active)return;
        if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED)return;
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(new NotificationChannel("restart","Restart reminders",NotificationManager.IMPORTANCE_DEFAULT));
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(c,"restart"):new Notification.Builder(c);
        PendingIntent action=PendingIntent.getActivity(c,2,new Intent(c,Home.class),PendingIntent.FLAG_IMMUTABLE);
        manager.notify(2,b.setSmallIcon(R.drawable.hostia).setContentTitle("Hostia is stopped")
            .setContentText("Tap to unlock your hub after restart.").setContentIntent(action).setAutoCancel(true).build());
    }

    static class Power extends BroadcastReceiver implements Runnable,SharedPreferences.OnSharedPreferenceChangeListener {
        final Context context;
        final Handler handler=new Handler(Looper.getMainLooper());
        final PowerManager.WakeLock lock;
        static volatile String status="";
        boolean plugged,closed;
        Power(Context c){
            context=c;
            lock=c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Hostia:Server");
            lock.setReferenceCounted(false);
            prefs(c).registerOnSharedPreferenceChangeListener(this);
            Intent i=c.registerReceiver(this,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if(i!=null)onReceive(c,i);
        }
        public void onReceive(Context c,Intent i){
            plugged=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0;
            run();
        }
        public void onSharedPreferenceChanged(SharedPreferences p,String name){run();}
        public void run(){
            handler.removeCallbacks(this);
            if(closed)return;
            boolean enabled=Hosting.enabled(context,"awake");
            if(enabled&&plugged){
                lock.acquire(120000L);
                status="Connected to power · CPU awake";
                handler.postDelayed(this,60000L);
            }else{
                if(lock.isHeld())lock.release();
                status=enabled?"On battery · normal sleep":"Normal sleep";
            }
        }
        void close(){
            closed=true;
            handler.removeCallbacks(this);
            prefs(context).unregisterOnSharedPreferenceChangeListener(this);
            context.unregisterReceiver(this);
            if(lock.isHeld())lock.release();
            status="";
        }
    }
}
