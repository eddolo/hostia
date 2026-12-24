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
    interface End {void done(String error,boolean completed);}
    private final MediaPlayer media=new MediaPlayer();
    private final SurfaceView video;
    private final LinearLayout controls;
    private final TextView status,clock,subtitle;
    private Captions captions;
    private int generation,picture;
    static final String[] RATIOS={"Auto","Landscape 16:9","Portrait 9:16","Standard 4:3","Square 1:1"};
    private static final int[] W={0,16,9,4,1},H={0,9,16,3,1};
    void aspect(int mode){picture=mode;if(ready)fit();}
    void subtitles(Captions.Track track,String url){
        int request=++generation;
        captions=null;subtitle.setVisibility(GONE);
        if(track==null&&url==null)return;
        new Thread(()->{
            try{
                Captions parsed=new Captions(track==null?Captions.download(url):hub.fetch(track.path,null));
                post(()->{if(!closed&&request==generation){captions=parsed;updateSubtitles();}});
            }catch(Exception e){post(()->{
                if(!closed&&request==generation)Toast.makeText(getContext(),"Subtitles unavailable. Check the file or direct HTTPS link.",Toast.LENGTH_LONG).show();
            });}
        },"TV subtitles").start();
    }
    private void updateSubtitles(){
        if(held!=0){subtitle.setVisibility(GONE);return;}
        if(!ready||closed||captions==null)return;
        String cue=captions.at(seeking?target:media.getCurrentPosition());
        if(!cue.contentEquals(subtitle.getText()))subtitle.setText(cue);
        subtitle.setVisibility(cue.isEmpty()?GONE:VISIBLE);
        LayoutParams lp=(LayoutParams)subtitle.getLayoutParams();
        int gap=controls.getVisibility()==VISIBLE?controls.getHeight()+dp(4):dp(24);
        if(gap!=lp.bottomMargin){lp.bottomMargin=gap;subtitle.setLayoutParams(lp);}
    }
    private final ProgressBar bar;
    private boolean buffering,playing,seeking;
    private int target;
    float speed=1f;
    void speed(float value){
        if(!ready||closed)return;
        try{
            media.setPlaybackParams(media.getPlaybackParams().setSpeed(value));
            if(!playing)media.pause();
            speed=value;
        }catch(RuntimeException e){Toast.makeText(getContext(),"Speed unavailable on this device",Toast.LENGTH_SHORT).show();}
    }
    private ImageView thumb;
    private volatile Hub.Stream probe;
    private int thumbAt=-1;
    private long sampleAt;
    private void sample(){
        if(android.os.Build.VERSION.SDK_INT<27||probe!=null||android.os.SystemClock.uptimeMillis()<sampleAt)return;
        sampleAt=android.os.SystemClock.uptimeMillis()+850;
        int pos=preview;
        if(Math.abs(thumbAt-pos)<1000)return;
        thumbAt=pos;
        Hub.Stream data=hub.new Stream(key,stream.getSize(),true);probe=data;
        new Thread(()->{
            android.media.MediaMetadataRetriever m=new android.media.MediaMetadataRetriever();
            try{
                m.setDataSource(data);
                android.graphics.Bitmap bitmap=m.getScaledFrameAtTime(pos*1000L,2,288,162);
                post(()->{
                    if(probe==data&&held!=0&&!closed&&bitmap!=null){
                        thumb.setImageBitmap(bitmap);thumb.setVisibility(VISIBLE);
                    }
                });
            }catch(Exception ignored){}finally{
                data.close();try{m.release();}catch(Exception ignored){}
                post(()->{if(probe==data)probe=null;});
            }
        },"TV seek preview").start();
    }
    private void clearThumb(){
        thumbAt=-1;
        if(thumb!=null){thumb.setVisibility(GONE);thumb.setImageDrawable(null);}
        if(probe!=null)probe.close();
    }
    private int held,origin,preview,rate;
    private long down;
    private boolean forward;
    private final Runnable scan=new Runnable(){
        public void run(){
            if(held==0||closed||!ready)return;
            if(party.state!=null&&!party.can()){endScan(false);return;}
            long elapsed=android.os.SystemClock.uptimeMillis()-down;
            rate=SeekRamp.rate(elapsed);
            preview=SeekRamp.position(origin,duration,elapsed,forward);
            if(elapsed>600)sample();
            show();
            postDelayed(this,75);
        }
    };
    void endScan(boolean commit){
        if(held==0)return;
        removeCallbacks(scan);held=0;clearThumb();
        if(!ready||closed)return;
        if(commit&&(party.state==null||party.can())){
            seek(preview);
            if(!playing)save(preview);
            if(party.state!=null&&!party.host())party.send("control","","",null);
        }
        if(playing)media.start();
        show();
    }
    public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(!focus)endScan(false);
    }
    protected void onWindowVisibilityChanged(int visibility){
        super.onWindowVisibilityChanged(visibility);
        if(visibility!=VISIBLE)endScan(false);
    }
    private int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    private TextView label(String value,int sp,int color){
        TextView t=new TextView(getContext());t.setText(value);t.setTextSize(sp);t.setTextColor(color);
        t.setSingleLine();t.setEllipsize(android.text.TextUtils.TruncateAt.END);return t;
    }
    private final Hub.Stream stream;
    private final Film film;
    private final Hub hub;
    private final End end;
    private boolean completed;
    final WatchParty party;
    int position(){return ready&&!closed?Math.max(0,seeking?target:media.getCurrentPosition()):0;}
    boolean running(){return ready&&playing&&held==0&&!closed&&!buffering&&!stream.waiting();}
    void follow(int ms,boolean play){
        if(!ready||closed||held!=0)return;
        if(!seeking&&Math.abs(position()-ms)>950)seek(ms);
        if(play!=playing){
            playing=play;
            if(play)media.start();else media.pause();
            show();
        }
    }
    private boolean lowered;
    void duck(boolean voice){
        if(ready&&!closed&&lowered!=voice){
            lowered=voice;float level=voice?.38f:1f;media.setVolume(level,level);
        }
    }
    private final String key;
    private final ExecutorService queue;
    private final int from;
    private boolean ready,closed,loading;
    private int duration,last;
    private final Runnable hide=this::fade;
    private void fade(){if(!closed&&ready&&playing&&!buffering&&!seeking)controls.setVisibility(GONE);}

    static String time(int ms){
        int s=Math.max(ms,0)/1000;
        if(s>=3600)return String.format(Locale.US,"%d:%02d:%02d",s/3600,s/60%60,s%60);
        return String.format(Locale.US,"%d:%02d",s/60,s%60);
    }
    Screen(Activity context,Hub h,Film f,String k,long length,int pos,ExecutorService tasks,End callback){
        super(context);hub=h;film=f;key=k;queue=tasks;end=callback;from=pos;
        stream=h.new Stream(k,length);
        setBackgroundColor(Color.BLACK);setKeepScreenOn(true);
        video=new SurfaceView(context);addView(video,new LayoutParams(-1,-1,Gravity.CENTER));
        controls=new LinearLayout(context);controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(38),dp(42),dp(38),dp(22));
        controls.setBackground(new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0,0xd2041019,0xf3041019}));
        thumb=new ImageView(context);thumb.setVisibility(GONE);thumb.setBackgroundColor(Color.BLACK);
        controls.addView(thumb,new LinearLayout.LayoutParams(dp(192),dp(108)));
        status=label("Buffering…",14,Cinema.MINT);controls.addView(status);
        LinearLayout row=new LinearLayout(context);row.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=label(f.name,23,Color.WHITE);title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        row.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        clock=label("",16,Color.WHITE);clock.setTypeface(android.graphics.Typeface.MONOSPACE);row.addView(clock);
        controls.addView(row);
        bar=new ProgressBar(context,null,android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Cinema.MINT));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x66ffffff));
        controls.addView(bar,new LinearLayout.LayoutParams(-1,dp(22)));
        controls.addView(label("◀ ▶  Tap 10s · Hold to scan      OK  Play / Pause      ↑  Time     ↓  Settings     Back  Hide bar",13,Cinema.MUTED));
        addView(controls,new LayoutParams(-1,-2,Gravity.BOTTOM));
        subtitle=new TextView(context);subtitle.setTextSize(21);subtitle.setTextColor(Color.WHITE);
        subtitle.setGravity(Gravity.CENTER);subtitle.setBackgroundColor(0xd0000000);subtitle.setMaxLines(4);
        subtitle.setPadding(dp(12),dp(3),dp(12),dp(3));subtitle.setVisibility(GONE);
        LayoutParams sub=new LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        sub.leftMargin=sub.rightMargin=dp(40);addView(subtitle,sub);
        party=new WatchParty(this,h);
        video.getHolder().addCallback(this);
    }
    private void fit(){
        if(closed)return;
        int w=media.getVideoWidth(),h=media.getVideoHeight();
        if(picture>0){w=W[picture];h=H[picture];}
        if(w<=0||h<=0||getWidth()==0||getHeight()==0)return;
        double ratio=Math.min((double)getWidth()/w,(double)getHeight()/h);
        int width=(int)Math.round(w*ratio),height=(int)Math.round(h*ratio);
        if(video.getLayoutParams().width!=width||video.getLayoutParams().height!=height)
            video.setLayoutParams(new LayoutParams(width,height,Gravity.CENTER));
    }
    protected void onSizeChanged(int w,int h,int oldW,int oldH){
        super.onSizeChanged(w,h,oldW,oldH);if(ready)fit();
    }
    public void surfaceCreated(SurfaceHolder holder){
        if(closed||loading)return;
        loading=true;
        media.setDisplay(holder);
        media.setOnErrorListener((m,a,b)->{finish(true);return true;});
        media.setOnVideoSizeChangedListener((m,w,h)->fit());
        media.setOnCompletionListener(m->{if(!closed){completed=true;last=duration;finish(false);}});
        media.setOnPreparedListener(m->{
            if(closed)return;
            duration=Math.max(0,m.getDuration());film.duration=duration;stream.tune(duration);bar.setMax(Math.max(1,duration));ready=true;fit();
            if(from>0&&from<duration)seek(from);
            playing=!waitingForParty;if(playing)m.start();show();post(tick);postDelayed(checkpoint,10000);
        });
        media.setOnSeekCompleteListener(m->{if(!closed){seeking=false;if(controls.getVisibility()==VISIBLE)show();}});
        media.setOnInfoListener((m,what,extra)->{
            if(!closed&&ready&&(what==MediaPlayer.MEDIA_INFO_BUFFERING_START||what==MediaPlayer.MEDIA_INFO_BUFFERING_END)){
                buffering=what==MediaPlayer.MEDIA_INFO_BUFFERING_START;if(buffering)stream.delayed();if(buffering||controls.getVisibility()==VISIBLE)show();
            }
            return false;
        });
        new Thread(()->{
            try{stream.warm();}catch(Exception error){post(()->finish(true));return;}
            post(()->{
                if(closed)return;
                try{media.setDataSource(stream);media.prepareAsync();}catch(Exception error){finish(true);}
            });
        },"TV startup").start();
    }
    public void surfaceChanged(SurfaceHolder h,int f,int w,int height){}
    public void surfaceDestroyed(SurfaceHolder h){if(!closed)finish(false);}
    private void render(){
        int pos=held!=0?preview:seeking?target:Math.max(0,media.getCurrentPosition());
        if(duration>0)pos=Math.min(duration,pos);
        String label=held!=0?(forward?"Forward  ":"Rewind  ")+(rate==0?"10s":rate+"×   ·   Release to seek"):seeking?"Seeking…":!playing?"Paused":buffering||stream.waiting()?"Buffering…":"Now playing";
        if(speed!=1f&&held==0)label+="   ·   "+speed+"×";
        if(!label.contentEquals(status.getText()))status.setText(label);
        String value=time(pos)+"  /  "+(duration>0?time(duration):"--:--");
        if(!value.contentEquals(clock.getText()))clock.setText(value);
        bar.setProgress(pos);
    }
    private void show(){
        controls.setVisibility(VISIBLE);render();
        removeCallbacks(hide);postDelayed(hide,4500);
    }
    boolean dismissControls(){
        if(held!=0){endScan(false);controls.setVisibility(GONE);return true;}
        if(controls.getVisibility()!=VISIBLE||!ready)return false;
        removeCallbacks(hide);controls.setVisibility(GONE);return true;
    }
    private void seek(int ms){
        target=Math.max(0,Math.min(Math.max(0,duration-1),ms));seeking=true;
        if(android.os.Build.VERSION.SDK_INT>=26)media.seekTo(target,MediaPlayer.SEEK_CLOSEST);
        else media.seekTo(target);
    }
    boolean waitingForParty;
    boolean pauseForMenu(){
        if(!ready||closed||!playing)return false;
        playing=false;media.pause();show();return true;
    }
    void resumeMenu(){
        if(!closed&&ready){playing=true;media.start();show();}
    }
    boolean key(KeyEvent e){
        int k=e.getKeyCode();
        boolean toggle=k==KeyEvent.KEYCODE_DPAD_CENTER||k==KeyEvent.KEYCODE_ENTER||k==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||
            k==KeyEvent.KEYCODE_MEDIA_PLAY||k==KeyEvent.KEYCODE_MEDIA_PAUSE;
        boolean left=k==KeyEvent.KEYCODE_DPAD_LEFT||k==KeyEvent.KEYCODE_MEDIA_REWIND;
        boolean right=k==KeyEvent.KEYCODE_DPAD_RIGHT||k==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
        boolean info=k==KeyEvent.KEYCODE_DPAD_UP||k==KeyEvent.KEYCODE_DPAD_DOWN||k==KeyEvent.KEYCODE_INFO;
        if(!toggle&&!left&&!right&&!info)return false;
        if(!ready||closed)return true;
        if(e.getAction()==KeyEvent.ACTION_UP){
            if(k==held)endScan(!e.isCanceled());
            return true;
        }
        if(e.getAction()!=KeyEvent.ACTION_DOWN)return true;
        if(held==k)return true;
        if(held!=0)endScan(true);
        if(info){show();return true;}
        if(party.state!=null&&!party.can()){
            party.show("Only the host controls playback");return true;
        }
        if(toggle){
            if(e.getRepeatCount()!=0)return true;
            playing=k==KeyEvent.KEYCODE_MEDIA_PLAY||(k!=KeyEvent.KEYCODE_MEDIA_PAUSE&&!playing);
            if(playing)media.start();else{media.pause();save(seeking?target:media.getCurrentPosition());}
        }else if(duration>0){
            if(e.getRepeatCount()>0)return true;
            held=k;forward=right;down=e.getEventTime();origin=position();
            if(playing)media.pause();
            scan.run();return true;
        }
        if(party.state!=null&&!party.host())party.send("control","","",null);
        show();return true;
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(closed||!ready)return;
            if(playing&&stream.waiting()&&controls.getVisibility()==VISIBLE)show();
            else if(playing&&controls.getVisibility()==VISIBLE)render();
            updateSubtitles();postDelayed(this,captions==null?250:100);
        }
    };
    private final Runnable checkpoint=new Runnable(){
        public void run(){
            if(closed||!ready)return;
            if(playing&&held==0&&!seeking)save(media.getCurrentPosition());
            postDelayed(this,10000);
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
    int[] audioTracks(){
        if(!ready||closed)return new int[0];
        MediaPlayer.TrackInfo[] tracks=media.getTrackInfo();
        int[] ids=new int[tracks.length];int count=0;
        for(int i=0;i<tracks.length;i++)if(tracks[i].getTrackType()==MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO)ids[count++]=i;
        return java.util.Arrays.copyOf(ids,count);
    }
    boolean activeAudio(int id){return ready&&!closed&&media.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO)==id;}
    void audio(int id){if(ready&&!closed)media.selectTrack(id);}
    void finish(boolean error){
        if(closed)return;
        closed=true;removeCallbacks(scan);held=0;clearThumb();party.close();removeCallbacks(hide);removeCallbacks(tick);removeCallbacks(checkpoint);setKeepScreenOn(false);
        if(ready&&!error)save(last==duration?duration:seeking?target:media.getCurrentPosition());
        ready=false;
        stream.close();
        media.release();
        queue.execute(()->{try{hub.api("cinema/stop/"+key,new JSONObject());}catch(Exception ignored){}});
        end.done(error?"Playback failed. Check access and connection, then try an MP4 with H.264 video and AAC audio.":null,completed&&party.state==null);
    }
}
