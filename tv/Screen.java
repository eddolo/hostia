package local.hostia.tv;

import android.app.Activity;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import org.json.JSONObject;
import local.hostia.tv.Library.Film;

final class Screen extends FrameLayout implements SurfaceHolder.Callback {
    interface End {void done(String error);}
    private final MediaPlayer media=new MediaPlayer();
    private final SurfaceView video;
    private final TextView status;
    private final Hub.Stream stream;
    private final Film film;
    private final Hub hub;
    private final End end;
    private final String key;
    private final ExecutorService queue;
    private final int from;
    private boolean ready,closed,loading;
    private int duration,last;
    private final Runnable hide=()->{if(!closed&&ready&&media.isPlaying())hideText();};
    private void hideText(){status.setVisibility(GONE);}
    static String time(int ms){
        int s=ms/1000;
        return String.format(Locale.US,"%d:%02d",s/60,s%60);
    }
    Screen(Activity context,Hub h,Film f,String k,int pos,ExecutorService tasks,End callback){
        super(context);hub=h;film=f;key=k;queue=tasks;end=callback;from=pos;
        stream=h.new Stream(k,f.size);
        setBackgroundColor(Color.BLACK);setKeepScreenOn(true);
        video=new SurfaceView(context);addView(video,new LayoutParams(-1,-1,Gravity.CENTER));
        status=new TextView(context);status.setText("Loading "+f.name+"…");status.setTextSize(18);
        status.setBackgroundColor(0xcf071820);status.setTextColor(Color.WHITE);status.setPadding(40,22,40,22);
        addView(status,new LayoutParams(-1,-2,Gravity.BOTTOM));
        video.getHolder().addCallback(this);
    }
    private void fit(){
        if(closed)return;
        int w=media.getVideoWidth(),h=media.getVideoHeight();
        if(w<=0||h<=0||getWidth()==0)return;
        double ratio=Math.min((double)getWidth()/w,(double)getHeight()/h);
        video.setLayoutParams(new LayoutParams((int)(w*ratio),(int)(h*ratio),Gravity.CENTER));
    }
    public void surfaceCreated(SurfaceHolder holder){
        if(closed||loading)return;
        loading=true;
        media.setDisplay(holder);
        media.setOnErrorListener((m,a,b)->{finish(true);return true;});
        media.setOnVideoSizeChangedListener((m,w,h)->fit());
        media.setOnCompletionListener(m->{if(!closed){last=duration;finish(false);}});
        media.setOnPreparedListener(m->{
            if(closed)return;
            duration=m.getDuration();ready=true;fit();
            if(from>0&&from<duration)m.seekTo(from);
            m.start();show();postDelayed(tick,10000);
        });
        try{media.setDataSource(stream);media.prepareAsync();}catch(Exception error){finish(true);}
    }
    public void surfaceChanged(SurfaceHolder h,int f,int w,int height){}
    public void surfaceDestroyed(SurfaceHolder h){if(!closed)finish(false);}
    private void show(){
        status.setVisibility(VISIBLE);
        status.setText((media.isPlaying()?"▶  ":"Paused   ")+time(media.getCurrentPosition())+" / "+time(duration)+"     "+film.name);
        removeCallbacks(hide);postDelayed(hide,2700);
    }
    boolean key(KeyEvent e){
        int k=e.getKeyCode();
        boolean toggle=k==KeyEvent.KEYCODE_DPAD_CENTER||k==KeyEvent.KEYCODE_ENTER||k==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||
            k==KeyEvent.KEYCODE_MEDIA_PLAY||k==KeyEvent.KEYCODE_MEDIA_PAUSE;
        boolean left=k==KeyEvent.KEYCODE_DPAD_LEFT||k==KeyEvent.KEYCODE_MEDIA_REWIND;
        boolean right=k==KeyEvent.KEYCODE_DPAD_RIGHT||k==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
        if(!toggle&&!left&&!right)return false;
        if(!ready||closed||e.getAction()!=KeyEvent.ACTION_DOWN)return true;
        if(toggle){
            if(e.getRepeatCount()!=0)return true;
            if(k==KeyEvent.KEYCODE_MEDIA_PAUSE||(k!=KeyEvent.KEYCODE_MEDIA_PLAY&&media.isPlaying()))media.pause();else media.start();
        }else media.seekTo(Math.max(0,Math.min(duration,media.getCurrentPosition()+(left?-10000:10000))));
        show();return true;
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(closed||!ready)return;
            save(media.getCurrentPosition());postDelayed(this,10000);
        }
    };
    private void save(int pos){
        if(duration<=0)return;
        int ms=Math.max(0,Math.min(duration,pos));
        film.position=ms<=1000||ms>=duration-1000?0:ms;
        queue.execute(()->{
            try{hub.api("cinema/progress",new JSONObject().put("key",key).put("seconds",ms/1000.0).put("length",duration/1000.0));}
            catch(Exception ignored){}
        });
    }
    void finish(boolean error){
        if(closed)return;
        closed=true;removeCallbacks(hide);removeCallbacks(tick);setKeepScreenOn(false);
        if(ready&&!error)save(last==duration?duration:media.getCurrentPosition());
        ready=false;
        stream.close();
        media.release();
        queue.execute(()->{try{hub.api("cinema/stop/"+key,new JSONObject());}catch(Exception ignored){}});
        end.done(error?"Playback failed. Check access and connection, then try an MP4 with H.264 video and AAC audio.":null);
    }
}
