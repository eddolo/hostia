package local.hostia.tv;

import android.app.Activity;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import local.hostia.tv.Library.Film;

final class Screen extends FrameLayout implements SurfaceHolder.Callback {
    interface End {void done(String error,boolean completed);}
    private final MediaPlayer media=new MediaPlayer();
    private final SurfaceView video;
    private final LinearLayout controls;
    private final TextView status,clock,subtitle,diagnostics,hint;
    private static final String HINT="◀ ▶   10s / hold to scan     Menu   Timeline     OK   Play / Pause     ↑   Info     ↓   Settings     Back   Hide";
    private static final String TIMELINE_HINT="◀ ▶   Move / hold for more     OK   Seek here     Back   Cancel";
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
        if(held!=0||timeline||pending.busy()){subtitle.setVisibility(GONE);return;}
        if(!ready||closed||captions==null)return;
        String cue=captions.at(lastPosition);
        if(!cue.contentEquals(subtitle.getText()))subtitle.setText(cue);
        subtitle.setVisibility(cue.isEmpty()?GONE:VISIBLE);
        LayoutParams lp=(LayoutParams)subtitle.getLayoutParams();
        int gap=controls.getVisibility()==VISIBLE?controls.getHeight()+dp(4):dp(24);
        if(gap!=lp.bottomMargin){lp.bottomMargin=gap;subtitle.setLayoutParams(lp);}
    }
    private final ProgressBar bar;
    private final SeekRamp.Pending pending=new SeekRamp.Pending();
    private boolean buffering,playing,started,timeline,infoVisible,waiting;
    private long lastStats;
    private int lastPosition;
    private String playbackError;
    boolean canConvert(){return playbackError==null;}
    float speed=1f;
    void speed(float value){
        if(!ready||closed)return;
        try{
            media.setPlaybackParams(media.getPlaybackParams().setSpeed(value));
            if(!started)media.pause();
            speed=value;
        }catch(RuntimeException e){Toast.makeText(getContext(),"Speed unavailable on this device",Toast.LENGTH_SHORT).show();}
    }
    private ImageView thumb;
    private volatile Hub.Stream probe;
    private int thumbAt=-1;
    private long sampleAt;
    private void sample(){
        if(android.os.Build.VERSION.SDK_INT<27||probe!=null||stream.waiting()||stream.buffer().reconnecting()||
            Runtime.getRuntime().maxMemory()<64L*1024*1024||android.os.SystemClock.uptimeMillis()<sampleAt)return;
        sampleAt=android.os.SystemClock.uptimeMillis()+850;
        int pos=preview;
        if(Math.abs(thumbAt-pos)<1000)return;
        thumbAt=pos;
        Hub.Stream data=hub.new Stream(key,stream.getSize(),true);probe=data;
        new Thread(()->{
            android.media.MediaMetadataRetriever m=null;
            try{
                m=new android.media.MediaMetadataRetriever();
                m.setDataSource(data);
                android.graphics.Bitmap bitmap=m.getScaledFrameAtTime(pos*1000L,2,288,162);
                post(()->{
                    if(probe==data&&(held!=0||timeline)&&thumbAt==pos&&!closed&&bitmap!=null){
                        thumb.setImageBitmap(bitmap);thumb.setVisibility(VISIBLE);
                    }
                });
            }catch(Exception ignored){}finally{
                data.close();try{if(m!=null)m.release();}catch(Exception ignored){}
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
            preview=timeline?SeekRamp.jump(origin,duration,elapsed,forward):SeekRamp.position(origin,duration,elapsed,forward);
            if(elapsed>600)sample();
            show();
            postDelayed(this,75);
        }
    };
    private void releaseKey(){
        removeCallbacks(scan);held=0;
    }
    void endScan(boolean commit){
        if(held==0&&!timeline)return;
        releaseKey();timeline=false;clearThumb();
        if(!ready||closed)return;
        if(commit&&(party.state==null||party.can())){
            seek(preview);
            if(party.state!=null&&!party.host())party.send("control","","",null);
        }
        syncPlayback();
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
    int position(){return ready&&!closed?(pending.busy()?pending.target():current()):0;}
    boolean wantsPlayback(){return ready&&playing&&!closed;}
    boolean running(){return ready&&playing&&held==0&&!timeline&&!closed&&!buffering&&!stream.waiting();}
    private int current(){
        if(!closed&&ready&&!pending.busy()&&!stream.waiting()){
            try{
                int pos=media.getCurrentPosition();
                if(pos>=0)lastPosition=duration>0?Math.min(pos,duration):pos;
            }catch(IllegalStateException ignored){} // Error callback may already be queued.
        }
        return lastPosition;
    }
    // Keep the viewer's play/pause choice separate from a temporary decoder
    // pause while scanning, waiting for a seek or reopening playback settings.
    private void syncPlayback(){
        if(!ready||closed)return;
        boolean want=playing&&held==0&&!timeline&&!pending.busy();
        if(want==started)return;
        try{
            if(want)media.start();else media.pause();
            started=want;
        }catch(IllegalStateException e){post(()->finish(true));}
    }
    void follow(int ms,boolean play){
        if(!ready||closed||held!=0||timeline)return;
        if(!pending.busy()&&Math.abs(position()-ms)>950)seek(ms);
        if(play!=playing){
            playing=play;
            syncPlayback();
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
    private final Library.Progress progress;
    private final int from;
    private boolean ready,closed,loading;
    private int duration;
    private final Runnable hide=this::fade;
    private void fade(){if(!closed&&ready&&playing&&!buffering&&!pending.busy()&&!timeline&&held==0&&!stream.waiting()){
        controls.setVisibility(GONE);infoVisible=false;
    }}

    static String time(int ms){
        int s=Math.max(ms,0)/1000;
        if(s>=3600)return String.format(Locale.US,"%d:%02d:%02d",s/3600,s/60%60,s%60);
        return String.format(Locale.US,"%d:%02d",s/60,s%60);
    }
    Screen(Activity context,Hub h,Film f,String k,long length,int pos,ExecutorService tasks,End callback){
        super(context);hub=h;film=f;key=k;end=callback;from=pos;
        String session=h.token;
        progress=new Library.Progress(h,f,k,tasks,()->context.runOnUiThread(()->{
            if(!context.isDestroyed()&&session.equals(h.token))
                Toast.makeText(context,"Could not sync Continue watching. Check your connection.",Toast.LENGTH_LONG).show();
        }));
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
        hint=label(HINT,13,Cinema.MUTED);controls.addView(hint);
        diagnostics=label("",13,Cinema.MUTED);diagnostics.setVisibility(GONE);controls.addView(diagnostics);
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
        media.setOnErrorListener((m,a,b)->{
            if(b==MediaPlayer.MEDIA_ERROR_TIMED_OUT||b==MediaPlayer.MEDIA_ERROR_IO)
                playbackError="Playback interrupted. Check your connection and resume the title.";
            if(a==MediaPlayer.MEDIA_ERROR_SERVER_DIED)
                playbackError="The TV media service stopped. Try again or restart the TV.";
            finish(true);return true;
        });
        media.setOnVideoSizeChangedListener((m,w,h)->fit());
        media.setOnCompletionListener(m->{
            if(closed||!ready)return;
            // Some Android decoders signal EOF after a failed range read.
            // Do not clear progress or autoplay the next film on a lost stream.
            if(stream.buffer().problem()!=null){finish(true);return;}
            if(pending.busy())return;
            completed=true;finish(false);
        });
        media.setOnPreparedListener(m->{
            if(closed)return;
            removeCallbacks(startup);
            duration=Math.max(0,m.getDuration());if(duration>0)film.duration=duration;stream.tune(duration);bar.setMax(Math.max(1,duration));ready=true;fit();
            if(from>0&&from<duration&&Library.resumeAt(from,duration)>0)seek(from);
            playing=!waitingForParty&&!menuPause;syncPlayback();show();post(tick);postDelayed(checkpoint,10000);
            Runnable callback=onReady;onReady=null;
            if(callback!=null)callback.run();
        });
        media.setOnSeekCompleteListener(m->{
            if(!closed&&pending.busy())afterSeek();
        });
        media.setOnInfoListener((m,what,extra)->{
            if(!closed&&ready&&(what==MediaPlayer.MEDIA_INFO_BUFFERING_START||what==MediaPlayer.MEDIA_INFO_BUFFERING_END)){
                buffering=what==MediaPlayer.MEDIA_INFO_BUFFERING_START;if(buffering)stream.delayed();if(buffering||controls.getVisibility()==VISIBLE)show();
            }
            return false;
        });
        postDelayed(startup,500);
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
    private final Runnable startup=new Runnable(){
        public void run(){
            if(closed||ready)return;
            status.setText(stream.buffer().reconnecting()?"Reconnecting…":"Buffering…");
            showStats();
            postDelayed(this,1000);
        }
    };
    private void showStats(){
        diagnostics.setVisibility(VISIBLE);
        long now=android.os.SystemClock.uptimeMillis();
        if(now>=lastStats){
            diagnostics.setText(stream.buffer().stats());
            lastStats=now+1000;
        }
    }
    private void render(){
        int pos=held!=0||timeline?preview:position();
        if(duration>0)pos=Math.min(duration,pos);
        String label=timeline?"Timeline   ·   "+Math.round(pos*100f/duration)+"%":
            held!=0?(forward?"Forward  ":"Rewind  ")+(rate==0?"10s":rate+"×   ·   Release to seek"):
            stream.buffer().reconnecting()?"Reconnecting…":pending.busy()?"Seeking…":!playing?"Paused":
            buffering||stream.waiting()?"Buffering…":"Now playing";
        if(speed!=1f&&held==0&&!timeline)label+="   ·   "+speed+"×";
        if(!label.contentEquals(status.getText()))status.setText(label);
        if(infoVisible||waiting)showStats();else diagnostics.setVisibility(GONE);
        String help=timeline?TIMELINE_HINT:HINT;
        if(!help.contentEquals(hint.getText()))hint.setText(help);
        String value=time(pos)+"  /  "+(duration>0?time(duration):"--:--");
        if(!value.contentEquals(clock.getText()))clock.setText(value);
        bar.setProgress(pos);
    }
    private void show(){
        controls.setVisibility(VISIBLE);render();
        removeCallbacks(hide);postDelayed(hide,4500);
    }
    boolean dismissControls(){
        if(held!=0||timeline){endScan(false);controls.setVisibility(GONE);infoVisible=false;return true;}
        if(controls.getVisibility()!=VISIBLE||!ready)return false;
        removeCallbacks(hide);controls.setVisibility(GONE);infoVisible=false;return true;
    }
    private void seek(int ms){
        if(duration<=0)return;
        int target=pending.request(ms,duration);
        if(target>=0)dispatchSeek(target);
    }
    private void dispatchSeek(int target){
        syncPlayback();
        try{
            if(android.os.Build.VERSION.SDK_INT>=26)media.seekTo(target,MediaPlayer.SEEK_CLOSEST);
            else media.seekTo(target);
            postDelayed(seekTimeout,15000);
        }catch(IllegalStateException e){post(()->finish(true));}
    }
    private final Runnable seekTimeout=new Runnable(){
        public void run(){
            if(closed||!ready||!pending.busy())return;
            if(stream.waiting()){postDelayed(this,2000);return;}
            // A few older players omit OnSeekComplete. Trust the actual
            // decoder position and continue rather than freezing the controls.
            afterSeek();
        }
    };
    private void afterSeek(){
        removeCallbacks(seekTimeout);
        int next=pending.complete();
        if(next>=0){dispatchSeek(next);return;}
        // Another read-ahead page may be waiting when the seek completes.
        // Keep the accepted target until the decoder can report its position.
        lastPosition=pending.target();
        current();
        if(!playing)save(lastPosition);
        syncPlayback();
        if(controls.getVisibility()==VISIBLE)show();
    }
    boolean waitingForParty;
    Runnable onReady;
    private boolean menuPause;
    boolean pauseForMenu(){
        if(closed)return false;
        if(!ready){menuPause=true;return true;}
        if(!playing)return false;
        playing=false;syncPlayback();save(position());show();return true;
    }
    void resumeMenu(){
        menuPause=false;
        if(!closed&&ready){playing=true;syncPlayback();show();}
    }
    boolean key(KeyEvent e){
        int k=e.getKeyCode();
        boolean toggle=k==KeyEvent.KEYCODE_DPAD_CENTER||k==KeyEvent.KEYCODE_ENTER||k==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||
            k==KeyEvent.KEYCODE_MEDIA_PLAY||k==KeyEvent.KEYCODE_MEDIA_PAUSE;
        boolean left=k==KeyEvent.KEYCODE_DPAD_LEFT||k==KeyEvent.KEYCODE_MEDIA_REWIND;
        boolean right=k==KeyEvent.KEYCODE_DPAD_RIGHT||k==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
        boolean info=k==KeyEvent.KEYCODE_DPAD_UP||k==KeyEvent.KEYCODE_DPAD_DOWN||k==KeyEvent.KEYCODE_INFO;
        boolean menu=k==KeyEvent.KEYCODE_MENU;
        if(!toggle&&!left&&!right&&!info&&!menu)return false;
        if(!ready||closed)return true;
        if(e.getAction()==KeyEvent.ACTION_UP){
            if(k==held){
                if(timeline&&!e.isCanceled()){releaseKey();show();}
                else endScan(!e.isCanceled());
            }
            return true;
        }
        if(e.getAction()!=KeyEvent.ACTION_DOWN)return true;
        if(held==k||e.getRepeatCount()!=0)return true;
        if(held!=0){if(timeline)releaseKey();else endScan(true);}
        if(info){infoVisible=true;show();return true;}
        if(party.state!=null&&!party.can()){
            if(timeline)endScan(false);
            party.show("Only the host controls playback");return true;
        }
        if(menu){
            if(timeline){endScan(false);return true;}
            if(duration>0){
                preview=position();timeline=true;
                syncPlayback();show();
            }else show();
            return true;
        }
        if(timeline&&toggle){endScan(true);return true;}
        if(toggle){
            playing=k==KeyEvent.KEYCODE_MEDIA_PLAY||(k!=KeyEvent.KEYCODE_MEDIA_PAUSE&&!playing);
            syncPlayback();
            if(!playing)save(position());
        }else if(duration>0){
            if(timeline)clearThumb();
            held=k;forward=right;down=e.getEventTime();origin=timeline?preview:position();
            syncPlayback();
            scan.run();return true;
        }
        if(party.state!=null&&!party.host())party.send("control","","",null);
        show();return true;
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(closed||!ready)return;
            if(timeline&&party.state!=null&&!party.can())endScan(false);
            boolean stalled=(playing||pending.busy())&&(stream.waiting()||buffering);
            if(waiting!=stalled){
                waiting=stalled;
                if(stalled||controls.getVisibility()==VISIBLE)show();
            }else if(controls.getVisibility()==VISIBLE&&(playing||infoVisible||pending.busy())&&held==0)render();
            else if(playing&&held==0&&!timeline)current();
            updateSubtitles();postDelayed(this,captions==null?250:100);
        }
    };
    private final Runnable checkpoint=new Runnable(){
        public void run(){
            if(closed||!ready)return;
            if(playing&&held==0&&!timeline&&!pending.busy()&&!waiting)save(position());
            postDelayed(this,10000);
        }
    };
    private void save(int pos){
        progress.save(pos,duration);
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
        if(error&&stream.buffer().problem()!=null)playbackError=stream.buffer().problem();
        int position=ready&&!completed&&!error?position():-1;
        if(error&&ready&&Library.resumeAt(lastPosition,duration)>0)position=lastPosition;
        closed=true;releaseKey();clearThumb();party.close();removeCallbacks(hide);removeCallbacks(tick);removeCallbacks(checkpoint);
        removeCallbacks(startup);removeCallbacks(seekTimeout);setKeepScreenOn(false);
        // An invite can be cancelled while its decoder is ready but before
        // membership is confirmed. The guest has not watched from zero.
        progress.finish(waitingForParty?-1:position,duration,completed&&!waitingForParty);
        ready=false;
        stream.close();
        media.release();
        end.done(error?(playbackError!=null?playbackError:"The TV couldn’t decode this title. Try Compatible playback or an H.264/AAC MP4."):null,completed&&party.state==null);
    }
}
