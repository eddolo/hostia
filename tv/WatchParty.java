package local.hostia.tv;

import android.graphics.Bitmap;
import android.view.*;
import android.widget.*;
import android.os.*;
import org.json.*;
import java.util.concurrent.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

// TV media stays on the pinned hub stream. The phone gets only an expiring room pass.
final class WatchParty {
    final Screen screen;
    final Hub hub;
    final Handler main=new Handler(Looper.getMainLooper());
    final ExecutorService network=Executors.newSingleThreadExecutor();
    final TextView notice,speaker;
    JSONObject state;
    boolean hidden,closed,busy;
    Runnable onChange;
    int failures,epoch;
    long lastMessage;
    WatchParty(Screen screen,Hub h){
        this.screen=screen;hub=h;
        notice=new TextView(screen.getContext());
        notice.setTextSize(16);notice.setTextColor(Cinema.TEXT);notice.setMaxLines(3);
        notice.setBackgroundColor(0xe0071820);notice.setPadding(dp(16),dp(8),dp(16),dp(8));notice.setVisibility(View.GONE);
        speaker=new TextView(screen.getContext());speaker.setTextSize(14);speaker.setTextColor(Cinema.MINT);
        speaker.setVisibility(View.GONE);speaker.setPadding(dp(12),dp(6),dp(12),dp(6));speaker.setBackgroundColor(0xe0071820);
        FrameLayout.LayoutParams tag=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);
        tag.setMargins(dp(32),dp(22),dp(32),0);screen.addView(speaker,tag);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END);
        lp.setMargins(dp(36),dp(22),dp(36),0);screen.addView(notice,lp);
    }
    int dp(int n){return Math.round(screen.getResources().getDisplayMetrics().density*n);}
    boolean host(){return state!=null&&state.optString("host").equals(state.optString("me"));}
    boolean can(){return host()||state!=null&&state.optBoolean("shared");}
    String code(){return state==null?"":state.optString("code");}
    String formatted(){String c=code();return c.length()==10?c.substring(0,5)+" "+c.substring(5):c;}
    private final Runnable fade=()->hideNotice();
    void hideNotice(){notice.setVisibility(View.GONE);if(hidden||state==null)speaker.setVisibility(View.GONE);}
    void show(String text){
        if(closed||hidden)return;
        main.removeCallbacks(fade);notice.setText(text);notice.setVisibility(View.VISIBLE);main.postDelayed(fade,5200);
    }
    private final Runnable tick=()->send(host()?"sync":"poll","","",null);
    void send(String action,String text,String to,Runnable done){
        send(action,text,to,done,null);
    }
    void send(String action,String text,String to,Runnable done,Runnable failure){
        if(closed)return;
        boolean poll=action.equals("sync")||action.equals("poll");
        if(!poll&&busy)return;
        if(!poll)busy=true;
        String key=action.equals("join")?text:code();
        int generation=epoch,position=screen.position();
        // A guest's seek can briefly buffer. Preserve their playback intent.
        boolean running=action.equals("control")?screen.wantsPlayback():screen.running();
        long rev=state==null?0:state.optLong("revision");
        network.execute(()->{
            try{
                JSONObject body=new JSONObject().put("action",action).put("code",key)
                    .put("text",text).put("to",to).put("position",position)
                    .put("playing",running).put("revision",rev).put("device","tv");
                JSONObject result=new JSONObject(hub.api("party",body));
                main.post(()->{
                    if(closed||epoch!=generation)return;
                    if(!poll)busy=false;
                    failures=0;
                    if(action.equals("leave")){reset();if(done!=null)done.run();return;}
                    boolean first=state==null;
                    if(first&&screen.speed!=1f)screen.speed(1f);
                    state=result;
                    if(!host()||(!first&&rev!=result.optLong("revision")))
                        screen.follow(result.optInt("position"),result.optBoolean("playing"));
                    JSONArray people=result.optJSONArray("people"),messages=result.optJSONArray("messages");
                    String name="";
                    for(int i=0;i<people.length();i++){
                        JSONObject person=people.optJSONObject(i);
                        if(person.optBoolean("speaking"))name=person.optString("user");
                    }
                    screen.duck(!name.isEmpty());
                    speaker.setText("●  "+name);
                    speaker.setVisibility(hidden||name.isEmpty()?View.GONE:View.VISIBLE);
                    if(first)show("Together   ·   "+formatted()+"   ·   "+people.length()+" watching");
                    if(messages.length()>0){
                        JSONObject m=messages.optJSONObject(messages.length()-1);
                        if(m.optLong("id")>lastMessage)show(m.optString("user")+"    "+m.optString("text"));
                        lastMessage=m.optLong("id");
                    }
                    if(first||poll){main.removeCallbacks(tick);main.postDelayed(tick,850);}
                    if(onChange!=null)onChange.run();
                    if(done!=null)done.run();
                });
            }catch(Exception e){main.post(()->{
                if(closed||epoch!=generation)return;
                if(!poll){
                    busy=false;
                    if(failure!=null)failure.run();
                    Toast.makeText(screen.getContext(),e instanceof Hub.Rejected?e.getMessage():"Could not reach the party. Check your connection and try again.",Toast.LENGTH_LONG).show();
                }else if(++failures<3)main.postDelayed(tick,1000);
                else{reset();if(onChange!=null)onChange.run();show("Party disconnected");}
            });}
        });
    }
    Bitmap qr(int side)throws Exception{
        String value=state.getString("ticket");
        if(!value.matches("[a-f0-9]{48}"))throw new Exception();
        BitMatrix matrix=new QRCodeWriter().encode(hub.origin+"/#party="+code()+"."+value,BarcodeFormat.QR_CODE,side,side);
        int[] pixels=new int[side*side];
        for(int y=0;y<side;y++)for(int x=0;x<side;x++)pixels[y*side+x]=matrix.get(x,y)?0xff000000:0xffffffff;
        return Bitmap.createBitmap(pixels,side,side,Bitmap.Config.ARGB_8888);
    }
    private void reset(){
        main.removeCallbacksAndMessages(null);screen.duck(false);epoch++;state=null;busy=false;lastMessage=0;hideNotice();
    }
    void close(){
        closed=true;onChange=null;main.removeCallbacksAndMessages(null);
        network.shutdownNow();
    }
}
