package local.hostia.tv;
import android.app.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.InputType;
import android.util.LruCache;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import local.hostia.tv.Library.Film;

public final class Cinema extends Activity {
    static final int BG=0xff070f12, PANEL=0xff18292e, MINT=0xff87f1cc, TEXT=0xfff4fbfa, MUTED=0xffb2cace;
    private static final int CONNECT=1,VERIFY=2,LOGIN=3,GRID=4,DETAIL=5,PLAYER=6,WAIT=7,PHONE=8,CAST=9,NEXT=10;
    private final ExecutorService tasks=Executors.newSingleThreadExecutor(), images=Executors.newFixedThreadPool(2);
    private final LruCache<String,Bitmap> covers=new LruCache<String,Bitmap>(6*1024*1024){
        protected int sizeOf(String k,Bitmap b){return b.getByteCount();}
    };
    private final Set<String> loading=new HashSet<>();
    private int page,revision,filter,index;
    private String query="",username="";
    private Hub hub;
    private Library library;
    private Film selected;
    private Screen player;
    private SharedPreferences prefs;
    private LinearLayout panel;
    private TextView message;
    private boolean paused;
    private Updates.Check updates;
    private void updateButton(LinearLayout row){
        updates.attach(button(row,"Check for updates",()->updates.click()));
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    protected void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("hostia",MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        updates=new Updates.Check(this);
        connect();
        updates.start(false);
        if(prefs.contains("session")&&prefs.contains("address"))openHub(prefs.getString("address",""));
    }
    private GradientDrawable box(int color){
        GradientDrawable bg=new GradientDrawable();bg.setColor(color);bg.setCornerRadius(dp(10));return bg;
    }
    private TextView text(String s,int size,int color){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setPadding(0,dp(4),0,dp(4));return t;
    }
    private void line(String s,int size,int color){panel.addView(text(s,size,color));}
    private LinearLayout row(){
        LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);panel.addView(r);return r;
    }
    private void focus(View v){
        v.setFocusable(true);v.setClickable(true);
        v.setBackground(box(PANEL));
        v.setOnFocusChangeListener((a,on)->{
            a.setBackground(box(on?MINT:PANEL));
            if(a instanceof TextView)((TextView)a).setTextColor(on?BG:TEXT);
        });
    }
    private TextView button(LinearLayout r,String label,Runnable action){
        TextView b=text(label,15,TEXT);focus(b);b.setGravity(Gravity.CENTER);
        b.setPadding(dp(13),dp(10),dp(13),dp(10));b.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.setMargins(0,dp(6),dp(7),dp(6));
        r.addView(b,p);return b;
    }
    // Some TV keyboards consume vertical arrows in single-line editors.
    private void fields(TextView submit,EditText... inputs){
        for(int i=0;i<inputs.length;i++){
            final EditText current=inputs[i];
            final View below=i+1<inputs.length?inputs[i+1]:submit;
            final View above=i>0?inputs[i-1]:null;
            current.setImeOptions(i+1==inputs.length?android.view.inputmethod.EditorInfo.IME_ACTION_DONE:android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
            current.setOnEditorActionListener((v,action,event)->{
                if(event!=null && event.getAction()!=KeyEvent.ACTION_DOWN)return true;
                if(below==submit){
                    android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
                    ime.hideSoftInputFromWindow(current.getWindowToken(),0);
                    submit.setFocusableInTouchMode(true);
                }
                below.requestFocus();return true;
            });
            current.setOnKeyListener((v,code,event)->{
                View next=code==KeyEvent.KEYCODE_DPAD_DOWN?below:code==KeyEvent.KEYCODE_DPAD_UP?above:null;
                if(next==null)return false;
                if(event.getAction()==KeyEvent.ACTION_DOWN)next.requestFocus();
                return true;
            });
        }
    }
    private EditText field(String hint,String value,boolean secret){
        EditText e=new EditText(this);e.setHint(hint);e.setHintTextColor(MUTED);e.setTextColor(TEXT);
        e.setTextSize(17);e.setSingleLine(true);e.setSaveEnabled(false);
        e.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        e.setText(value);e.setSelectAllOnFocus(true);
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(128)});
        panel.addView(e,new LinearLayout.LayoutParams(-1,dp(46)));return e;
    }
    private Hub.Stream preview;
    private void layout(int state,String title){
        scanningPoster=false;attempted.clear();
        if(preview!=null){preview.close();preview=null;}
        revision++;page=state;
        panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(36),dp(21),dp(36),dp(18));panel.setBackgroundColor(BG);
        if(state==GRID)setContentView(panel);
        else{
            ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
            scroll.setBackgroundColor(BG);scroll.addView(panel);setContentView(scroll);
        }
        if(state!=GRID)line("▶   H O S T I A    /    "+(state==DETAIL?"C I N E M A":"T V"),14,MINT);
        if(!title.isEmpty())line(title,27,TEXT);
        message=text("",15,0xffffc497);message.setVisibility(View.GONE);panel.addView(message);
    }
    private void warn(String s){message.setText(s);message.setVisibility(View.VISIBLE);}
    private void help(){startActivity(new Intent(this,Guide.class));}
    private void connect(){
        connect(prefs.getString("address",""),false);
    }
    private void connect(String draft,boolean retry){
        layout(CONNECT,"Watch your own library");
        line("Enter the address shown in the owner’s Network or Internet screen.",16,MUTED);
        line("HUB ADDRESS",13,MINT);
        EditText input=field("Enter hub IP",draft,false);
        input.setSelectAllOnFocus(!retry);
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if(retry)input.setSelection(input.length());
        line("On home Wi-Fi, enter just the IP. Port 47832 is automatic. For Internet sharing, include :47834.",15,MUTED);
        LinearLayout actions=row();
        TextView next=button(actions,"Connect",()->{
            String address=input.getText().toString();
            try{Hub.normalize(address);}catch(java.io.IOException invalid){
                warn(invalid instanceof Hub.Rejected?invalid.getMessage():"Check the IP address.");
                input.setSelectAllOnFocus(false);input.requestFocus();input.setSelection(input.length());return;
            }
            openHub(address);
        });
        fields(next,input);
        button(actions,"Help",this::help);updateButton(actions);
        if(prefs.contains("address")){
            button(actions,"Forget TV pairing",()->{prefs.edit().clear().apply();connect();});
            if(retry)input.requestFocus();else{next.setFocusableInTouchMode(true);next.requestFocus();}
        }else input.requestFocus();
        line("Use a member or viewer account. For a shared TV, ask the owner for a dedicated viewer.",15,MUTED);
    }
    private void openHub(String address){
        run("Checking the hub…",()->{
            Hub result=new Hub(address);
            Session.resume(prefs,result);
            return result;
        },result->{
            hub=result;
            if(!hub.origin.equals(prefs.getString("address",""))||!hub.fingerprint.equals(prefs.getString("pin",""))){
                verify();return;
            }
            if(!hub.token.isEmpty()){
                username=prefs.getString("user","");hub.cookie=prefs.getString("cookie","");
                refresh();return;
            }
            boolean expired=prefs.contains("session");
            prefs.edit().remove("session").apply();
            login();
            if(expired)warn("Session ended. Enter your password again. Leave the pairing code blank on a paired TV.");
        },()->connect(address,true));
    }
    private void verify(){
        layout(VERIFY,"Check this hub with its owner");
        line(hub.origin,16,MINT);
        line("Compare every pair below with the SHA-256 fingerprint on the owner’s screen. If anything differs, cancel.",16,TEXT);
        for(int n=0;n<4;n++){
            TextView t=text(hub.fingerprint.substring(n*24,n*24+23),18,MINT);
            t.setTypeface(Typeface.MONOSPACE);panel.addView(t);
        }
        LinearLayout actions=row();
        TextView cancel=button(actions,"Cancel",this::connect);
        cancel.setFocusableInTouchMode(true);cancel.requestFocus();
        button(actions,"Fingerprints match",()->{
            prefs.edit().clear().putString("address",hub.origin).putString("pin",hub.fingerprint).apply();login();
        });
    }
    private void login(){
        layout(LOGIN,"Sign in to Cinema");
        line(hub.origin,14,MUTED);
        EditText user=field("Username",prefs.getString("user",""),false);
        EditText pass=field("Password","",true);
        EditText code=field("Pairing code if this TV is new","",true);
        EditText factor=field("Authenticator or recovery code if enabled","",true);
        LinearLayout r=row();
        CheckBox remember=new CheckBox(this);
        remember.setText("Stay signed in · 1 hour unless trusted by owner");
        remember.setTextColor(TEXT);remember.setTextSize(15);
        remember.setOnFocusChangeListener((v,on)->v.setBackgroundColor(on?0xff286660:Color.TRANSPARENT));
        panel.addView(remember);
        TextView signIn=button(r,"Sign in",()->{
            String u=user.getText().toString().trim(), p=pass.getText().toString(), c=code.getText().toString().trim(), f=factor.getText().toString().trim();
            if(u.isEmpty()||p.isEmpty()){warn("Enter the account name and password.");return;}
            Hub h=hub;
            boolean persist=remember.isChecked();
            h.cookie=u.equals(prefs.getString("user",""))?prefs.getString("cookie",""):"";
            run("Signing in…",()->{
                JSONObject data=new JSONObject().put("user",u).put("password",p);
                if(!c.isEmpty())data.put("code",c);
                if(!f.isEmpty())data.put("factor",f);
                h.token=new JSONObject(h.api("login",data)).getString("token");
                if(persist)try{return Session.seal(h,u);}catch(Exception unavailable){return "";}
                return "";
            },sealed->signedIn(h,u,persist,sealed),this::login);
        });
        fields(signIn,user,pass,code,factor);
        TextView phone=button(r,"Use phone",()->startPhone(remember.isChecked()));
        button(r,"Change hub",this::connect);button(r,"Help",this::help);updateButton(r);
        if(getResources().getConfiguration().screenWidthDp<760){
            for(int i=0;i<r.getChildCount();i++){
                TextView item=(TextView)r.getChildAt(i);item.setTextSize(13);item.setPadding(dp(6),dp(9),dp(6),dp(9));
            }
        }
        line("Use a fresh pairing code only on first sign-in. Passwords are never saved.",14,MUTED);
        phone.setFocusableInTouchMode(true);phone.requestFocus();
    }
    private void signedIn(Hub h,String user,boolean persist,String sealed){
        username=user;
        SharedPreferences.Editor edit=prefs.edit().putString("user",user).putString("cookie",h.cookie).remove("session");
        if(!sealed.isEmpty())edit.putString("session",sealed);
        else if(persist)Toast.makeText(this,"Could not store this session securely. Sign in again after restarting.",Toast.LENGTH_LONG).show();
        edit.apply();refresh();
    }
    private PhoneLogin pending;
    private void startPhone(boolean persist){
        Hub h=hub;
        h.cookie=prefs.getString("cookie","");
        int side=dp(Math.max(140,Math.min(280,getResources().getConfiguration().screenHeightDp-150)));
        run("Creating QR code…",()->new PhoneLogin(h,persist,side),request->{
            if(paused){tasks.execute(request::cancel);login();return;}
            pending=request;
            layout(PHONE,"Sign in with your phone");
            LinearLayout pair=row();
            ImageView qr=new ImageView(this);
            qr.setImageBitmap(request.qr);qr.setContentDescription("Scan to approve this TV");
            pair.addView(qr,new LinearLayout.LayoutParams(side,side));
            LinearLayout instructions=new LinearLayout(this);instructions.setOrientation(LinearLayout.VERTICAL);
            instructions.setPadding(dp(25),0,0,0);
            pair.addView(instructions,new LinearLayout.LayoutParams(0,-2,1));
            instructions.addView(text("1   Scan on the same Wi-Fi",18,TEXT));
            instructions.addView(text("Check the hub address and certificate before entering your details.",14,MUTED));
            instructions.addView(text(h.origin,14,MINT));
            instructions.addView(text("2   Enter these digits on your phone",16,TEXT));
            TextView digits=text(request.digits.substring(0,3)+" "+request.digits.substring(3),30,MINT);
            digits.setTypeface(Typeface.MONOSPACE);instructions.addView(digits);
            TextView timer=text("Waiting for approval…",14,MUTED);instructions.addView(timer);
            TextView back=button(row(),"Cancel",this::cancelPhone);back.setFocusableInTouchMode(true);back.requestFocus();
            pollPhone(request,timer);
        },this::login);
    }
    private void cancelPhone(){
        PhoneLogin q=pending;pending=null;
        if(q!=null)tasks.execute(q::cancel);
        login();
    }
    private void pollPhone(PhoneLogin q,TextView timer){
        if(q!=pending||isDestroyed())return;
        long remaining=q.until-SystemClock.elapsedRealtime();
        if(remaining<=0){cancelPhone();warn("QR code expired. Choose Use phone again.");return;}
        timer.setText("Expires in "+Screen.time((int)remaining));
        tasks.execute(()->{
            try{
                String response=q.h.api("tv/poll",q.proof);
                if(response.equals("null")){
                    browser.postDelayed(()->pollPhone(q,timer),1800);return;
                }
                JSONObject grant=new JSONObject(response);
                String u=grant.getString("user");
                String token=grant.getString("token");
                q.h.token=token;
                String saved="";
                if(q.remember)try{saved=Session.seal(q.h,u);}catch(Exception ignored){}
                String sealed=saved;
                runOnUiThread(()->{
                    if(q!=pending){
                        if(token.equals(q.h.token))q.h.token="";
                        new Thread(()->{
                            try{q.h.discardSession(token);}catch(Exception ignored){}
                        },"Close cancelled session").start();
                        return;
                    }
                    pending=null;signedIn(q.h,u,q.remember,sealed);
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(q!=pending)return;
                    cancelPhone();warn(e instanceof Hub.Rejected?e.getMessage():"Phone sign-in interrupted. Try again.");
                });
            }
        });
    }
    private interface Job<T>{T call()throws Exception;}
    private interface Done<T>{void accept(T data);}
    private <T> void run(String label,Job<T> job,Done<T> done,Runnable recover){
        layout(WAIT,label);int id=revision;
        button(row(),"Cancel",this::logout);
        tasks.execute(()->{
            try{
                T value=job.call();
                runOnUiThread(()->{if(id==revision)done.accept(value);});
            }catch(Exception e){
                String error=e instanceof Hub.Rejected?e.getMessage():
                    e instanceof java.net.SocketTimeoutException?"Hub timed out. Check the same home network and allow Hostia in the PC firewall.":
                    e instanceof java.net.ConnectException?"Cannot reach the hub. Check the address and start Network sharing.":
                    e instanceof javax.net.ssl.SSLException?"Secure connection failed. Check TV updates and reconnect to verify the hub certificate.":
                    e instanceof java.security.GeneralSecurityException?"Certificate check failed. Check the TV date and time and reconnect.":
                    "Check the hub address, sharing and network. ("+e.getClass().getSimpleName()+")";
                runOnUiThread(()->{if(id==revision){recover.run();warn(error);}});
            }
        });
    }
    private void logout(){
        stopAudio();playlist.clear();album=musicQuery=musicError="";offset=0;repeatSong=likedOnly=false;status=null;
        featured=null;backdrop=null;queue=null;retain="";cards=null;poster=null;
        if(player!=null){player.finish(false);player=null;}
        prefs.edit().remove("session").apply();
        Hub old=hub;hub=null;library=null;selected=null;username="";query="";index=filter=0;
        covers.evictAll();loading.clear();
        if(old!=null&&!old.token.isEmpty())tasks.execute(()->{try{old.api("logout",new JSONObject());}catch(Exception ignored){}});
        connect();
    }
    private void refresh(){
        Hub h=hub;run("Finding videos…",()->new Library(h),l->{library=l;grid();},this::logout);
    }
    private void filter(int n){filter=n;query="";index=0;grid();}
    private final Handler browser=new Handler(Looper.getMainLooper());
    private GridView cards;
    private final Runnable poll=new Runnable(){
        public void run(){
            if(page!=GRID||paused||isDestroyed())return;
            int id=revision;
            Hub source=hub;
            Library shown=library;
            images.execute(()->{
                Library next=null;
                try{
                    JSONArray items=source.get("cinema/media").getJSONArray("items");
                    if(!shown.disk.equals(items.toString()))next=new Library(source,items);
                }catch(Hub.Rejected denied){
                    if(denied.expired)runOnUiThread(()->{
                        if(page==GRID&&revision==id&&hub==source){
                            prefs.edit().remove("session").apply();source.token="";library=null;covers.evictAll();
                            login();warn("Session ended. Enter your password to continue.");
                        }
                    });
                }catch(Exception ignored){}
                Library updated=next;
                runOnUiThread(()->{
                    if(page!=GRID||revision!=id||paused||isDestroyed())return;
                    if(updated!=null){
                        if(cards!=null&&cards.hasFocus()){
                            Film choice=(Film)cards.getSelectedItem();
                            if(choice!=null)retain=choice.key;
                        }
                        library=updated;grid();
                    }else schedulePoll();
                });
            });
        }
    };
    private String retain="";
    private void schedulePoll(){
        browser.removeCallbacks(poll);
        if(page==GRID&&!paused)browser.postDelayed(poll,6000);
    }
    private String receiver;
    private void endCast(){
        Hub source=hub;String path=receiver;receiver=null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(path!=null)tasks.execute(()->{try{source.fetch(path,new JSONObject());}catch(Exception ignored){}});
        grid();
    }
    private void cast(){
        pauseAudio();
        layout(CAST,"Hostia Cast");
        int id=revision;
        Hub source=hub;
        line("On the hub PC, open Cinema in Chrome or Edge and choose Hostia Cast.",16,TEXT);
        TextView code=text("Connecting…",30,MINT);panel.addView(code);
        line("Enter this code within two minutes. Silent preview. Press Back to stop.",15,MUTED);
        button(row(),"Back",this::endCast).requestFocus();
        tasks.execute(()->{
            try{
                String digits=new JSONArray("["+source.api("cast/open",new JSONObject())+"]").getString(0);
                if(!digits.matches("[0-9]{8}"))throw new Exception();
                String path="cast/view/"+digits;
                runOnUiThread(()->{
                    if(revision!=id)return;
                    receiver=path;code.setText(digits.substring(0,4)+" "+digits.substring(4));
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    pollCast(id,source,path,new ImageView(this));
                });
            }catch(Exception e){runOnUiThread(()->{if(revision==id)code.setText("Check LAN sharing and hub 0.38 or later.");});}
        });
    }
    private void pollCast(int id,Hub source,String path,ImageView view){
        if(revision!=id||paused)return;
        tasks.execute(()->{
            try{
                byte[] data=source.fetch(path,null);
                Bitmap frame=null;
                if(data.length>0){
                    BitmapFactory.Options size=new BitmapFactory.Options();size.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(data,0,data.length,size);
                    if(size.outWidth<1||size.outHeight<1||size.outWidth>1280||size.outHeight>720)throw new Exception();
                    frame=BitmapFactory.decodeByteArray(data,0,data.length);
                    if(frame==null)throw new Exception();
                }
                Bitmap next=frame;
                runOnUiThread(()->{
                    if(revision!=id)return;
                    if(next!=null){
                        if(view.getParent()==null){view.setBackgroundColor(Color.BLACK);setContentView(view);}
                        view.setImageBitmap(next);
                    }
                    browser.postDelayed(()->pollCast(id,source,path,view),view.getParent()==null?600:100);
                });
            }catch(Exception e){runOnUiThread(()->{
                if(revision==id){endCast();Toast.makeText(this,"Cast ended. Open Cast for a new code.",Toast.LENGTH_LONG).show();}
            });}
        });
    }
    private String folder="";
    private void folders(){
        layout(DETAIL,"Folders");selected=null;
        TreeSet<String> labels=new TreeSet<>();
        for(Film f:library.all)labels.add(f.folder.isEmpty()?"Linked folder":f.folder);
        button(row(),"All videos",()->filter(0)).requestFocus();
        for(String label:labels)button(row(),label,()->{folder=label;filter(3);});
    }
    private ImageView backdrop;
    private TextView heroName,heroMeta,heroGroup;
    private Film featured;
    private void spotlight(){
        FrameLayout hero=new FrameLayout(this);
        int high=Math.min(270,Math.max(108,(int)(getResources().getConfiguration().screenHeightDp*.36f)));
        panel.addView(hero,new LinearLayout.LayoutParams(-1,dp(high)));
        backdrop=new ImageView(this);backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(backdrop,new FrameLayout.LayoutParams(-1,-1));
        View shade=new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{BG,0xec070f12,0x55070f12,0x10070f12}));
        hero.addView(shade);
        View fade=new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x50070f12,0x00070f12,0x00070f12,BG}));
        hero.addView(fade);
        LinearLayout labels=new LinearLayout(this);labels.setOrientation(LinearLayout.VERTICAL);labels.setGravity(Gravity.CENTER_VERTICAL);
        heroGroup=text("",12,MINT);heroGroup.setLetterSpacing(.17f);heroGroup.setSingleLine();
        heroName=text("",high<160?26:36,TEXT);heroName.setTypeface(Typeface.DEFAULT_BOLD);heroName.setLetterSpacing(-.03f);
        heroName.setMaxLines(high<160?1:2);heroName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heroMeta=text("",14,MUTED);heroMeta.setSingleLine();
        labels.addView(heroGroup);labels.addView(heroName);labels.addView(heroMeta);
        hero.addView(labels,new FrameLayout.LayoutParams(dp(getResources().getConfiguration().screenWidthDp*6/10),-1));
        featured=null;
    }
    private void feature(Film f){
        if(page!=GRID||backdrop==null)return;
        if(f!=featured){
            backdrop.animate().cancel();backdrop.setAlpha(.45f);backdrop.animate().alpha(1f).setDuration(240);
        }
        featured=f;
        heroName.setText(f.name);
        heroGroup.setText((f.folder.isEmpty()?"Linked folder":f.folder).toUpperCase(Locale.ROOT));
        heroMeta.setText(metadata(f)+(f.position>0?"    ·    Resume "+Screen.time(f.position):"    ·    OK for details"));
        backdrop.setImageBitmap(covers.get(f.key));
    }
    private static final int MUSIC=11;
    private android.media.MediaPlayer radio;
    private Hub.Stream audioStream;
    private String audioKey="",musicQuery="",album="";
    private int audioGeneration,at,offset;
    private boolean readySong,repeatSong,likedOnly,startSong;
    private final List<Film> playlist=new ArrayList<>();
    private TextView status;
    private String musicError="";
    private void stopAudio(){
        audioGeneration++;readySong=startSong=false;
        if(audioStream!=null){audioStream.close();audioStream=null;}
        if(radio!=null){radio.release();radio=null;}
        if(!audioKey.isEmpty()){
            String k=audioKey;Hub h=hub;audioKey="";
            tasks.execute(()->stopPreview(h,k));
        }
    }
    private void pauseAudio(){
        startSong=false;
        if(readySong&&radio.isPlaying())radio.pause();
        updateAudio();
    }
    private void updateAudio(){
        if(page!=MUSIC||status==null)return;
        String now=playlist.isEmpty()?"Choose a song":playlist.get(at).name;
        if(!musicError.isEmpty())now=musicError;
        else if(readySong){
            int t=radio.getCurrentPosition()/1000,d=Math.max(0,radio.getDuration()/1000);
            now=(radio.isPlaying()?"Playing   ·   ":"Paused   ·   ")+String.format(Locale.ROOT,"%d:%02d / %d:%02d   ·   ",t/60,t%60,d/60,d%60)+now;
        }else if(!playlist.isEmpty())now="Opening   ·   "+now;
        status.setText(now);
        status.removeCallbacks(tickAudio);
        if(readySong&&radio.isPlaying())status.postDelayed(tickAudio,1000);
    }
    private final Runnable tickAudio=this::updateAudio;
    private void musicFail(){
        stopAudio();musicError="Unavailable. Check access, update the hub or try MP3.";updateAudio();
    }
    private void tune(int n){
        if(n<0||n>=playlist.size()||paused)return;
        stopAudio();at=n;startSong=true;musicError="";updateAudio();
        int generation=audioGeneration;Hub h=hub;Film track=playlist.get(n);
        tasks.execute(()->{
            try{
                String k=openKey(h,track);
                runOnUiThread(()->{
                    if(generation!=audioGeneration){
                        if(!tasks.isShutdown())tasks.execute(()->stopPreview(h,k));
                        else new Thread(()->stopPreview(h,k)).start();
                        return;
                    }
                    audioKey=k;
                    try{
                        audioStream=h.new Stream(k,track.size);
                        radio=new android.media.MediaPlayer();
                        radio.setOnErrorListener((m,a,b)->{if(m==radio)musicFail();return true;});
                        radio.setOnPreparedListener(m->{
                            if(m!=radio)return;
                            readySong=true;m.setLooping(repeatSong);
                            if(startSong&&!paused&&page!=PLAYER)m.start();
                            updateAudio();
                        });
                        radio.setOnCompletionListener(m->{
                            if(m!=radio)return;
                            if(at+1<playlist.size()&&startSong&&!paused&&page!=PLAYER)tune(at+1);
                            else updateAudio();
                        });
                        radio.setDataSource(audioStream);radio.prepareAsync();
                    }catch(Exception e){musicFail();}
                });
            }catch(Exception e){runOnUiThread(()->{if(generation==audioGeneration)musicFail();});}
        });
    }
    private void toggleSong(){
        if(!readySong){if(!playlist.isEmpty())tune(at);return;}
        if(radio.isPlaying())pauseAudio();else{startSong=true;radio.start();updateAudio();}
    }
    private void music(){
        layout(MUSIC,"Music");
        status=text("",18,MINT);status.setSingleLine();panel.addView(status);updateAudio();
        LinearLayout nav=row();
        button(nav,"Cinema",this::grid);
        TextView play=button(nav,"Play / Pause",this::toggleSong);
        button(nav,"Previous",()->tune(at-1));button(nav,"Next",()->tune(at+1));
        button(nav,"−15s",()->{if(readySong)radio.seekTo(Math.max(0,radio.getCurrentPosition()-15000));});
        button(nav,"+15s",()->{if(readySong)radio.seekTo(Math.min(radio.getDuration(),radio.getCurrentPosition()+15000));});
        button(nav,repeatSong?"Repeat on":"Repeat off",()->{repeatSong=!repeatSong;if(readySong)radio.setLooping(repeatSong);music();});
        List<Film> list=new ArrayList<>();
        Set<String> groups=new TreeSet<>();
        for(Film t:library.songs){
            groups.add(t.folder);
            if((!likedOnly||t.saved)&&(album.isEmpty()||album.equals(t.folder))&&
               (t.name+" "+t.folder).toLowerCase(Locale.ROOT).contains(musicQuery.toLowerCase(Locale.ROOT)))list.add(t);
        }
        LinearLayout filters=row();
        button(filters,"All songs",()->{offset=0;likedOnly=false;album=musicQuery="";music();});
        button(filters,likedOnly?"Liked ✓":"Liked",()->{offset=0;likedOnly=!likedOnly;music();});
        button(filters,"Folders",()->{
            layout(MUSIC,"Music folders");status=null;
            button(row(),"All folders",()->{offset=0;album="";music();});
            for(String g:groups)button(row(),g,()->{offset=0;album=g;music();});
        });
        button(filters,"Search",()->{
            layout(MUSIC,"Search music");status=null;
            EditText q=field("Song or folder",musicQuery,false);
            fields(button(row(),"Search",()->{offset=0;musicQuery=q.getText().toString().trim();music();}),q);q.requestFocus();
        });
        if(!list.isEmpty())button(filters,"Shuffle",()->{playlist.clear();playlist.addAll(list);Collections.shuffle(playlist);tune(0);});
        button(filters,"Refresh",()->{Hub h=hub;run("Finding songs…",()->new Library(h),l->{library=l;offset=0;music();},this::logout);});
        line(list.size()+" tracks    ·    "+(album.isEmpty()?"All folders":album)+"    "+musicQuery,15,MUTED);
        if(list.isEmpty())line(library.songs.isEmpty()?"Upload songs to Drive or Shared Files, then refresh.":"No matches. Choose All songs.",17,TEXT);
        if(offset>=list.size())offset=0;
        if(offset>0)button(row(),"Earlier songs",()->{offset-=40;music();});
        for(int i=offset;i<Math.min(offset+40,list.size());i++){
            Film t=list.get(i);int pos=i;
            LinearLayout r=row();
            TextView entry=button(r,t.name+"    ·    "+t.folder,()->{playlist.clear();playlist.addAll(list);tune(pos);});
            entry.setSingleLine();entry.setEllipsize(android.text.TextUtils.TruncateAt.END);
            entry.setLayoutParams(new LinearLayout.LayoutParams(0,dp(47),1));
            TextView star=button(r,t.saved?"Liked ♥":"Like",()->{});
            star.setOnClickListener(v->{
                Hub h=hub;star.setEnabled(false);
                tasks.execute(()->{
                    try{
                        boolean save=!t.saved;h.api("cinema/watchlist",t.json().put("saved",save));
                        runOnUiThread(()->{t.saved=save;star.setEnabled(true);star.setText(save?"Liked ♥":"Like");});
                    }catch(Exception e){runOnUiThread(()->{star.setEnabled(true);if(page==MUSIC)warn("Could not save favorite.");});}
                });
            });
        }
        if(offset+40<list.size())button(row(),"More songs",()->{offset+=40;music();});
        play.requestFocus();
    }
    private void grid(){
        layout(GRID,"");cards=null;schedulePoll();
        LinearLayout r=row();
        TextView brand=text("▶  Hostia   ",getResources().getConfiguration().screenWidthDp<960?15:20,TEXT);
        brand.setTypeface(Typeface.DEFAULT_BOLD);r.addView(brand);
        TextView all=button(r,"All videos",()->filter(0));
        button(r,"Music",this::music);button(r,"Continue",()->filter(1));button(r,"Watchlist",()->filter(2));
        button(r,"Folders",this::folders);button(r,"Search",this::search);button(r,"Refresh",this::refresh);button(r,"Cast",this::cast);
        updates.attach(button(r,"Updates",()->updates.click()),true);
        button(r,"Sign out",this::logout);
        if(getResources().getConfiguration().screenWidthDp<1170){
            for(int j=1;j<r.getChildCount();j++){
                TextView item=(TextView)r.getChildAt(j);
                item.setTextSize(getResources().getConfiguration().screenWidthDp<850?11:13);item.setPadding(dp(4),dp(8),dp(4),dp(8));
            }
        }
        ArrayList<Film> list=new ArrayList<>();
        for(Film f:library.all){
            if(filter==3&&!folder.equals(f.folder.isEmpty()?"Linked folder":f.folder))continue;
            if((filter==1&&f.position<=0)||(filter==2&&!f.saved))continue;
            if((f.name+" "+f.folder).toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)))list.add(f);
        }
        if(!list.isEmpty())spotlight();
        line((query.isEmpty()?new String[]{"All videos","Continue watching","Watchlist",folder}[filter]:"Results for "+query)+"   ·   "+list.size()+"     /     "+username,16,MUTED);
        if(list.isEmpty()){
            line(library.all.isEmpty()?"No videos yet. Ask the owner to share videos with this account.":"Nothing here yet. Choose All videos to browse.",18,TEXT);
            all.requestFocus();return;
        }
        if(!retain.isEmpty()){
            for(int i=0;i<list.size();i++)if(retain.equals(list.get(i).key))index=i;
            retain="";
        }
        GridView g=new GridView(this);cards=g;g.setNumColumns(getResources().getConfiguration().screenWidthDp>=900?4:3);
        g.setVerticalSpacing(dp(10));g.setHorizontalSpacing(dp(10));
        GradientDrawable ring=box(Color.TRANSPARENT);ring.setStroke(dp(3),MINT);
        g.setSelector(ring);g.setDrawSelectorOnTop(true);
        panel.addView(g,new LinearLayout.LayoutParams(-1,0,1));
        int id=revision;
        BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return list.size();}
            public Object getItem(int i){return list.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View ignored,ViewGroup parent){
                Film film=list.get(i);FrameLayout frame=new FrameLayout(Cinema.this);
                frame.setPadding(dp(4),dp(4),dp(4),dp(4));
                frame.setLayoutParams(new AbsListView.LayoutParams(-1,dp(Math.max(94,Math.min(174,(getResources().getConfiguration().screenWidthDp-110)*9/(16*(getResources().getConfiguration().screenWidthDp>=900?4:3)))))));
                int[] colors={0xff344969,0xff31574f,0xff74424c,0xff4a4066};
                GradientDrawable grad=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{colors[i%4],0xff102532});
                grad.setCornerRadius(dp(8));View bg=new View(Cinema.this);bg.setBackground(grad);frame.addView(bg);
                Bitmap cover=covers.get(film.key);
                if(cover!=null){
                    ImageView art=new ImageView(Cinema.this);art.setImageBitmap(cover);art.setScaleType(ImageView.ScaleType.CENTER_CROP);frame.addView(art);
                }else if(film.cover&&loading.add(film.key)){
                    Hub source=hub;
                    images.execute(()->{
                        Bitmap image=null;
                        try{
                            byte[] b=source.fetch("cinema/cover/"+film.source+"/"+film.id,null);
                            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
                            BitmapFactory.decodeByteArray(b,0,b.length,o);
                            if(o.outWidth>0&&o.outHeight>0&&o.outWidth<=4096&&o.outHeight<=4096){
                                o.inJustDecodeBounds=false;o.inSampleSize=1;while(o.outWidth/o.inSampleSize>640||o.outHeight/o.inSampleSize>480)o.inSampleSize*=2;
                                image=BitmapFactory.decodeByteArray(b,0,b.length,o);
                            }
                        }catch(Exception ignoredFailure){}
                        Bitmap result=image;
                        runOnUiThread(()->{if(source==hub){
                            loading.remove(film.key);
                            if(result!=null){
                                covers.put(film.key,result);
                                if(id==revision){notifyDataSetChanged();if(featured==film)feature(film);}
                                else if(page==DETAIL&&selected==film&&poster!=null)poster.setImageBitmap(result);
                            }
                        }});
                    });
                }
                TextView title=text((film.saved?"★  ":"")+film.name,16,TEXT);
                title.setGravity(Gravity.CENTER);title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                if(cover!=null)title.setBackgroundColor(0xc0071820);
                frame.addView(title,new FrameLayout.LayoutParams(-1,-2,cover==null?Gravity.CENTER:Gravity.BOTTOM));
                if(cover==null&&!film.folder.isEmpty()){
                    TextView sub=text(film.folder,12,MUTED);
                    sub.setSingleLine(true);sub.setGravity(Gravity.CENTER);
                    sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    frame.addView(sub,new FrameLayout.LayoutParams(-1,dp(32),Gravity.BOTTOM));
                }
                if(film.position>0){
                    TextView clock=text("  ▶  "+Screen.time(film.position)+"  ",12,MINT);
                    clock.setBackgroundColor(0xd0070f12);frame.addView(clock,new FrameLayout.LayoutParams(-2,-2));
                    if(film.duration>0){
                        ProgressBar progress=new ProgressBar(Cinema.this,null,android.R.attr.progressBarStyleHorizontal);
                        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(MINT));
                        progress.setMax(film.duration);progress.setProgress(film.position);
                        frame.addView(progress,new FrameLayout.LayoutParams(-1,dp(5),Gravity.BOTTOM));
                    }
                }
                return frame;
            }
        };
        g.setOnScrollListener(new AbsListView.OnScrollListener(){
            public void onScrollStateChanged(AbsListView v,int state){}
            public void onScroll(AbsListView v,int start,int visible,int count){
                if(visible>0&&!scanningPoster){browser.removeCallbacks(fillPosters);browser.postDelayed(fillPosters,260);}
            }
        });
        g.setAdapter(adapter);g.setOnItemClickListener((a,v,i,k)->{index=i;selected=list.get(i);resetQueue();details();});
        g.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> a,View v,int i,long k){
                if(page!=GRID||id!=revision)return;
                index=i;feature(list.get(i));
            }
            public void onNothingSelected(AdapterView<?> a){}
        });
        index=Math.min(index,list.size()-1);feature(list.get(index));g.requestFocus();g.setSelection(index);
    }
    private void search(){
        layout(DETAIL,"Search videos");selected=null;
        EditText input=field("Title or folder",query,false);
        fields(button(row(),"Search",()->{query=input.getText().toString().trim();index=filter=0;grid();}),input);input.requestFocus();
    }
    private ImageView poster;
    private String openKey(Hub h,Film film)throws Exception{
        String key=(String)new JSONTokener(h.api("cinema",film.json())).nextValue();
        if(!key.matches("[0-9a-f]{64}"))throw new java.io.IOException();
        return key;
    }
    private boolean scanningPoster;
    private final Set<String> attempted=new HashSet<>();
    private final Runnable fillPosters=()->{
        if(page!=GRID||cards==null||paused||scanningPoster)return;
        for(int i=cards.getFirstVisiblePosition();i>=0&&i<=cards.getLastVisiblePosition();i++){
            Film f=(Film)cards.getItemAtPosition(i);
            if(f!=null&&!f.cover&&covers.get(f.key)==null&&attempted.add(f.key)){
                scanningPoster=true;still(f,revision,null);return;
            }
        }
    };
    private void posterDone(int id){
        runOnUiThread(()->{
            if(id!=revision||page!=GRID)return;
            scanningPoster=false;
            browser.postDelayed(fillPosters,150);
        });
    }
    private void still(Film f,int id,TextView meta){
        Hub h=hub;
        // Open keys in the same order as Play. An old thumbnail must never replace a new player.
        tasks.execute(()->{
            try{
                String key=openKey(h,f);
                runOnUiThread(()->{
                    if(id!=revision||h!=hub||paused){
                        posterDone(id);
                        if(!tasks.isShutdown())tasks.execute(()->stopPreview(h,key));
                        return;
                    }
                    Hub.Stream src=h.new Stream(key,f.size,true);preview=src;
                    images.execute(()->{
                        android.media.MediaMetadataRetriever m=new android.media.MediaMetadataRetriever();
                        try{
                            m.setDataSource(src);
                            int duration=Integer.parseInt(m.extractMetadata(9));
                            int w=Integer.parseInt(m.extractMetadata(18)),height=Integer.parseInt(m.extractMetadata(19));
                            if(w<=0||height<=0||(long)w*height>16777216L)return;
                            long us=Math.min(3000000L,duration*200L);
                            Bitmap b;
                            int limit=meta==null?360:720;
                            float ratio=Math.min(1f,Math.min((float)limit/w,limit*.75f/height));
                            if(Build.VERSION.SDK_INT>=27)b=m.getScaledFrameAtTime(us,2,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(height*ratio)));
                            else if((long)w*height<=2200000L)b=m.getFrameAtTime(us,2);
                            else return;
                            if(b==null)return;
                            float scale=Math.min(1f,Math.min((float)limit/b.getWidth(),limit*.75f/b.getHeight()));
                            Bitmap frame=Bitmap.createScaledBitmap(b,Math.max(1,Math.round(scale*b.getWidth())),Math.max(1,Math.round(scale*b.getHeight())),true);
                            runOnUiThread(()->{
                                if(id==revision&&h==hub){
                                    f.duration=duration;covers.put(f.key,frame);
                                    if(meta!=null){meta.setText(metadata(f));poster.setImageBitmap(frame);}
                                    else if(cards!=null){((BaseAdapter)cards.getAdapter()).notifyDataSetChanged();if(featured==f)feature(f);}
                                }
                            });
                        }catch(Exception ignored){}finally{
                            src.close();try{m.release();}catch(Exception ignored){}
                            stopPreview(h,key);posterDone(id);
                        }
                    });
                });
            }catch(Exception ignored){posterDone(id);}
        });
    }
    private void stopPreview(Hub h,String key){
        try{h.api("cinema/stop/"+key,new JSONObject());}catch(Exception ignored){}
    }
    private String metadata(Film f){
        return (f.duration>0?Screen.time(f.duration)+"    ·    ":"")+f.format+"    ·    "+
            android.text.format.Formatter.formatShortFileSize(this,f.size);
    }
    private void details(){
        showingSettings=false;
        Film f=selected;layout(DETAIL,"");
        panel.setBackground(new GradientDrawable(GradientDrawable.Orientation.TR_BL,new int[]{0xff163e49,BG,0xff040d14}));
        LinearLayout hero=row();
        LinearLayout copy=new LinearLayout(this);copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(0,dp(10),dp(22),dp(12));
        hero.addView(copy,new LinearLayout.LayoutParams(0,-2,1.05f));
        TextView group=text("CINEMA    /    "+(f.folder.isEmpty()?"Linked folder":f.folder),14,MINT);
        group.setSingleLine();group.setEllipsize(android.text.TextUtils.TruncateAt.END);copy.addView(group);
        TextView name=text(f.name,30,TEXT);name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(3);name.setEllipsize(android.text.TextUtils.TruncateAt.END);copy.addView(name);
        TextView meta=text(metadata(f),15,MUTED);copy.addView(meta);
        if(f.position>0&&f.duration>0){
            ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            progress.setProgressTintList(android.content.res.ColorStateList.valueOf(MINT));
            progress.setMax(f.duration);progress.setProgress(f.position);copy.addView(progress);
            copy.addView(text(Screen.time(f.duration-f.position)+" left",13,MINT));
        }
        FrameLayout art=new FrameLayout(this);
        GradientDrawable shade=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff296268,0xff253552,0xff111828});
        shade.setCornerRadius(dp(14));art.setBackground(shade);art.setClipToOutline(true);
        hero.addView(art,new LinearLayout.LayoutParams(0,dp(Math.min(265,getResources().getConfiguration().screenHeightDp/2)),1f));
        TextView fallback=text(f.name,22,TEXT);fallback.setGravity(Gravity.CENTER);fallback.setMaxLines(3);
        fallback.setPadding(dp(16),0,dp(16),0);fallback.setTypeface(Typeface.DEFAULT_BOLD);
        art.addView(fallback,new FrameLayout.LayoutParams(-1,-1));
        poster=new ImageView(this);poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(poster,new FrameLayout.LayoutParams(-1,-1));
        Bitmap image=covers.get(f.key);
        if(image!=null)poster.setImageBitmap(image);
        else if(!f.cover)still(f,revision,meta);
        LinearLayout r=row();
        r.setPadding(0,dp(10),0,dp(8));
        button(r,f.position>0?"▶  Resume "+Screen.time(f.position):"▶  Play",()->play(f.position)).requestFocus();
        if(f.position>0)button(r,"Restart",()->play(0));
        button(r,f.saved?"Remove from watchlist":"Save for later",()->{
            Hub h=hub;
            run("Updating watchlist…",()->h.api("cinema/watchlist",f.json().put("saved",!f.saved)),v->{f.saved=!f.saved;details();},this::details);
        });
        button(r,"Back",this::grid);
        LinearLayout jumps=row();
        if(queue.step(f,-1)!=null)button(jumps,"Previous",()->jump(-1));
        if(queue.step(f,1)!=null)button(jumps,"Next",()->jump(1));
        button(jumps,"Playback settings",this::settings);
        button(jumps,"Watch party",()->{openParty=true;play(f.position);});
        line("Autoplay "+(auto()?"on":"off")+"   ·   "+PlayQueue.MODES[mode()]+"   ·   ↓ Settings during playback",13,MINT);
        if(!f.note.isEmpty())line(f.note,16,TEXT);
        line("OK  Pause or play      ◀ ▶  Skip 10s      ↑  Show time",13,MUTED);
    }
    private PlayQueue queue;
    private String preference(String key){return username+"."+key;}
    private boolean auto(){return prefs.getBoolean(preference("auto"),false);}
    private int mode(){return prefs.getInt(preference("mode"),0);}
    private void resetQueue(){queue=new PlayQueue(library.all,selected,mode());}
    private boolean showingSettings;
    private void settings(){
        showingSettings=true;
        layout(DETAIL,"Playback settings");
        button(row(),"Autoplay: "+(auto()?"On":"Off"),()->{
            prefs.edit().putBoolean(preference("auto"),!auto()).apply();settings();
        }).requestFocus();
        line("Play order    /    Saved on this TV",15,MINT);
        LinearLayout choices=row();
        for(int i=0;i<PlayQueue.MODES.length;i++){
            int pick=i;
            if(i==2)choices=row();
            button(choices,(mode()==i?"✓  ":"")+PlayQueue.MODES[i],()->{
                prefs.edit().putInt(preference("mode"),pick).apply();resetQueue();details();
            });
        }
        line("Random shuffles the library once. Similar titles matches names before an episode or part number.",14,MUTED);
        button(row(),"Done",this::details);
    }
    private void jump(int step){
        Film f=queue.step(selected,step);
        if(f==null)return;
        if(player!=null)player.finish(false);
        selected=f;retain=f.key;play(0);
    }
    private void upNext(){
        Film next=queue.step(selected,1);
        if(next==null){details();return;}
        layout(NEXT,"Up next");
        line(next.name,25,TEXT);
        line(next.folder.isEmpty()?PlayQueue.MODES[mode()]:next.folder,16,MUTED);
        TextView timer=text("",20,MINT);panel.addView(timer);
        LinearLayout actions=row();
        button(actions,"Play now",()->jump(1)).requestFocus();
        button(actions,"Cancel",this::details);
        int id=revision;
        new Runnable(){
            int left=8;
            public void run(){
                if(id!=revision||paused)return;
                if(left==0){jump(1);return;}
                timer.setText("Starting in "+left--+" seconds");
                browser.postDelayed(this,1000);
            }
        }.run();
    }
    private ScrollView menu;
    private String videoPref(String kind){
        return preference(kind+"."+selected.key+"."+selected.size);
    }
    private int aspect(){return prefs.getInt(videoPref("aspect"),0);}
    private void loadCaptions(){
        String pick=prefs.getString(videoPref("track"),"");
        if("off".equals(pick)||selected.tracks.isEmpty())return;
        for(Captions.Track track:selected.tracks)if(track.name.equals(pick)){
            player.subtitles(track,null);return;
        }
        player.subtitles(selected.tracks.get(0),null);
    }
    private LinearLayout options(String title){
        menu.removeAllViews();
        LinearLayout list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(30),dp(14),dp(30),dp(16));
        list.addView(text(title,18,MINT));menu.addView(list);
        menu.scrollTo(0,0);return list;
    }
    private void selectFirst(TextView first){
        first.setFocusableInTouchMode(true);first.requestFocus();
    }
    private void pictureMenu(){
        LinearLayout list=options("Picture shape    /    This video");
        TextView first=null;
        for(int i=0;i<Screen.RATIOS.length;i++){
            int mode=i;
            TextView b=button(list,(i==aspect()?"✓  ":"")+Screen.RATIOS[i],()->{
                prefs.edit().putInt(videoPref("aspect"),mode).apply();
                player.aspect(mode);closeMenu();
            });
            if(i==aspect())first=b;
        }
        if(first!=null)selectFirst(first);
    }
    private void subtitleMenu(){
        LinearLayout list=options("Subtitles    /    This video");
        TextView off=button(list,"Off",()->{
            prefs.edit().putString(videoPref("track"),"off").apply();
            player.subtitles(null,null);closeMenu();
        });
        for(Captions.Track track:selected.tracks){
            TextView item=button(list,track.name,()->{
                prefs.edit().putString(videoPref("track"),track.name).apply();
                player.subtitles(track,null);closeMenu();
            });
            item.setSingleLine(true);item.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        if(selected.tracks.isEmpty())list.addView(text("No matching SRT or VTT in this folder.",14,MUTED));
        button(list,"Load HTTPS link",this::subtitleLink);
        selectFirst(off);
    }
    private void subtitleLink(){
        LinearLayout list=options("Load subtitles for this playback");
        list.addView(text("The TV will contact the website directly. Use a trusted HTTPS link to a UTF-8 SRT or VTT up to 1 MiB.",14,MUTED));
        EditText link=new EditText(this);link.setSingleLine(true);link.setHint("https://");link.setSaveEnabled(false);
        link.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        link.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2048)});
        list.addView(link,new LinearLayout.LayoutParams(-1,-2));
        TextView load=button(list,"Load subtitles",()->{
            String value=link.getText().toString().trim();
            if(!value.startsWith("https://")){link.setError("Enter a direct HTTPS link");return;}
            player.subtitles(null,value);closeMenu();
        });
        fields(load,link);link.requestFocus();
    }
    private boolean resumeVideo;
    private void closeMenu(){
        if(menu==null)return;
        if(player!=null){
            player.removeView(menu);
            player.waitingForParty=false;
            if(resumeVideo&&!paused&&player.party.state==null)player.resumeMenu();
        }
        menu=null;
    }
    private EditText partyField(LinearLayout list,String hint,boolean digits){
        EditText field=new EditText(this);
        field.setHint(hint);field.setHintTextColor(MUTED);field.setSingleLine(true);field.setTextColor(TEXT);
        field.setInputType(digits?InputType.TYPE_CLASS_NUMBER:InputType.TYPE_CLASS_TEXT);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(digits?10:240)});
        list.addView(field,new LinearLayout.LayoutParams(-1,dp(45)));return field;
    }
    private void partyMenu(){
        if(menu==null||player==null)return;
        WatchParty party=player.party;
        JSONObject room=party.state;
        LinearLayout list=options(room==null?"Hostia Together":"Together    /    "+party.formatted());
        LinearLayout actions=new LinearLayout(this);list.addView(actions);
        if(room==null){
            TextView create=button(actions,"Start watch party",()->party.send("create","","",this::partyMenu));
            list.addView(text("To join, open the same video and enter the host’s ten digits.",15,MUTED));
            EditText code=partyField(list,"Party code",true);
            fields(button(list,"Join party",()->party.send("join",code.getText().toString(),"",this::partyMenu)),code);
            selectFirst(create);return;
        }
        TextView back=button(actions,"Watch",this::closeMenu);
        button(actions,"Connect phone",()->party.send("pair","","",()->{
            if(menu==null||player==null)return;
            LinearLayout qr=options("Scan with your phone   ·   Private pass   ·   90 seconds");
            try{
                int size=dp(Math.max(140,Math.min(290,getResources().getConfiguration().screenHeightDp-145)));
                ImageView image=new ImageView(this);image.setImageBitmap(party.qr(size));qr.addView(image,new LinearLayout.LayoutParams(size,size));
                qr.addView(text("Check the hub address before connecting. Use headphones for calls.",14,MUTED));
            }catch(Exception e){qr.addView(text("Request another QR code.",15,TEXT));}
            selectFirst(button(qr,"Done",this::partyMenu));
        }));
        button(actions,party.hidden?"Show chat":"Cinema mode",()->{party.hidden=!party.hidden;party.hideNotice();closeMenu();});
        button(actions,party.host()?"End party":"Leave",()->party.send("leave","","",this::closeMenu));
        LinearLayout reactions=new LinearLayout(this);list.addView(reactions);
        for(String emoji:new String[]{"♥","😂","👏","😮"})button(reactions,emoji,()->party.send("chat",emoji,"",this::closeMenu));
        button(reactions,"Chat",()->{
            LinearLayout chat=options("Party chat");
            EditText input=partyField(chat,"Message the party",false);
            fields(button(chat,"Send",()->party.send("chat",input.getText().toString(),"",this::closeMenu)),input);
            JSONArray messages=room.optJSONArray("messages");
            for(int i=messages.length()-1;i>=0;i--){
                JSONObject m=messages.optJSONObject(i);
                chat.addView(text(m.optString("user")+"    "+m.optString("text"),15,TEXT));
            }
            input.requestFocus();
        });
        if(party.host())button(list,room.optBoolean("shared")?"Only host controls":"Allow guest controls",()->party.send("share","","",this::partyMenu));
        if(room.optBoolean("linked"))button(list,"Disconnect phone",()->party.send("unpair","","",this::partyMenu));
        JSONArray members=room.optJSONArray("people");
        for(int i=0;i<members.length();i++){
            JSONObject p=members.optJSONObject(i);String id=p.optString("id");
            LinearLayout row=new LinearLayout(this);list.addView(row);
            row.addView(text((p.optBoolean("voice")?"●  ":"")+p.optString("user")+(id.equals(room.optString("host"))?" · Host   ":"   "),16,MINT));
            if(party.host()&&!id.equals(room.optString("me"))){
                button(row,p.optBoolean("quiet")?"Allow call":"Mute",()->party.send("mute","",id,this::partyMenu));
                button(row,"Remove",()->party.send("remove","",id,this::partyMenu));
            }
        }
        selectFirst(back);
    }
    private void audioMenu(){
        try{
            LinearLayout list=options("Audio tracks");
            TextView back=button(list,"Return to video",this::closeMenu);
            int n=0;
            for(int id:player.audioTracks()){
                button(list,"Track "+(++n)+(player.activeAudio(id)?"   ·   Selected":""),()->{
                    try{player.audio(id);}catch(RuntimeException e){Toast.makeText(this,"Track unavailable",Toast.LENGTH_SHORT).show();}
                    closeMenu();
                });
            }
            selectFirst(back);
        }catch(RuntimeException e){closeMenu();}
    }
    private void queueMenu(){
        resumeVideo=player.party.state==null&&player.pauseForMenu();
        menu=new ScrollView(this);menu.setBackgroundColor(0xf0071820);
        player.addView(menu,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout list=options("Playback    /    "+PlayQueue.MODES[mode()]);
        TextView focus=null;
        for(int delta:new int[]{-1,1}){
            Film f=queue.step(selected,delta);
            if(f==null)continue;
            TextView item=button(list,(delta<0?"Previous   ·   ":"Next   ·   ")+f.name,()->jump(delta));
            item.setSingleLine(true);item.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if(focus==null)focus=item;
        }
        LinearLayout controls=new LinearLayout(this);list.addView(controls);
        TextView picture=button(controls,"Picture · "+Screen.RATIOS[aspect()],this::pictureMenu);
        button(controls,"Subtitles",this::subtitleMenu);
        button(controls,"Audio",this::audioMenu);
        button(controls,player.party.state==null?"Watch party":"Together · "+player.party.formatted(),this::partyMenu);
        button(list,"Return to video",this::closeMenu);
        selectFirst(focus==null?picture:focus);
    }
    private static final int PREPARE=12;
    private void prepare(Film f,int pos,boolean together){
        layout(PREPARE,"Preparing compatible playback");
        line(f.name,20,MINT);
        line("Your hub is preparing this video. The first play may take several minutes. You can return to Cinema while it finishes.",16,TEXT);
        button(row(),"Back to details",this::details).requestFocus();
        checkPrepared(hub,f,pos,together,revision);
    }
    private void checkPrepared(Hub h,Film f,int pos,boolean together,int id){
        if(id!=revision||paused||page!=PREPARE||h!=hub)return;
        tasks.execute(()->{
            try{
                JSONObject result=new JSONObject(h.api("cinema/compatible",f.json()));
                String key=result.getString("key");long size=result.getLong("size");
                if(!key.isEmpty()&&(!key.matches("[0-9a-f]{64}")||size<=0))throw new java.io.IOException();
                runOnUiThread(()->{
                    if(id!=revision||paused||h!=hub)return;
                    if(key.isEmpty())browser.postDelayed(()->checkPrepared(h,f,pos,together,id),2500);
                    else openScreen(h,f,key,size,pos,together,true);
                });
            }catch(Exception e){runOnUiThread(()->{
                if(id==revision){details();warn(e instanceof Hub.Rejected?e.getMessage():"Could not reach the hub. Try again.");}
            });}
        });
    }
    private boolean openParty;
    private void play(int pos){
        pauseAudio();
        boolean together=openParty;openParty=false;
        Hub h=hub;Film film=selected;
        if(film.compatible&&film.source.equals("disk")&&film.format.matches("AVI|FLV|WMV|MPG|MPEG")){prepare(film,pos,together);return;}
        run("Opening video…",()->openKey(h,film),key->{
            if(paused){
                tasks.execute(()->{try{h.api("cinema/stop/"+key,new JSONObject());}catch(Exception ignored){}});
                details();return;
            }
            openScreen(h,film,key,film.size,pos,together,false);
        },this::details);
    }
    private void openScreen(Hub h,Film film,String key,long size,int pos,boolean together,boolean compatible){
            page=PLAYER;revision++;
            player=new Screen(this,h,film,key,size,pos,tasks,(error,completed)->{
                player=null;
                menu=null;
                if(error!=null&&!compatible&&!paused&&film.compatible&&film.source.equals("disk")){
                    prepare(film,pos,together);return;
                }
                if(completed&&error==null&&!paused&&auto())upNext();
                else{details();if(error!=null)warn(error);}
            });
            player.aspect(aspect());setContentView(player);loadCaptions();
            if(together){player.waitingForParty=true;queueMenu();resumeVideo=true;partyMenu();}
    }
    public void onBackPressed(){
        if(page==PREPARE){details();return;}
        if(menu!=null){closeMenu();return;}
        if(page==NEXT||(page==DETAIL&&selected!=null&&showingSettings)){details();return;}
        if(page==MUSIC){if(status==null)music();else grid();return;}
        if(page==CAST){endCast();return;}
        if(page==PHONE){cancelPhone();return;}
        if(page==PLAYER){player.finish(false);return;}
        if(page==DETAIL){grid();return;}
        if(page==GRID&&(filter!=0||!query.isEmpty())){filter(0);return;}
        if(page==CONNECT){super.onBackPressed();return;}
        logout();
    }
    public boolean dispatchKeyEvent(KeyEvent e){
        if(menu!=null)return super.dispatchKeyEvent(e);
        int key=e.getKeyCode();
        if((page==MUSIC||page==GRID||page==DETAIL)&&!playlist.isEmpty()&&
            (key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||key==KeyEvent.KEYCODE_MEDIA_NEXT||key==KeyEvent.KEYCODE_MEDIA_PREVIOUS)){
            if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0){
                if(key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)toggleSong();else tune(at+(key==KeyEvent.KEYCODE_MEDIA_NEXT?1:-1));
            }
            return true;
        }
        if(player!=null&&(key==KeyEvent.KEYCODE_DPAD_DOWN||key==KeyEvent.KEYCODE_MEDIA_NEXT||key==KeyEvent.KEYCODE_MEDIA_PREVIOUS)){
            if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0){
                if(key==KeyEvent.KEYCODE_DPAD_DOWN)queueMenu();else jump(key==KeyEvent.KEYCODE_MEDIA_NEXT?1:-1);
            }
            return true;
        }
        if(player!=null&&player.key(e))return true;
        return super.dispatchKeyEvent(e);
    }
    private long lastInput;
    private final Runnable activityPulse=new Runnable(){
        public void run(){
            if(paused)return;
            Hub h=hub;
            if(h!=null&&!h.token.isEmpty()&&(lastInput!=0||player!=null&&player.running()||readySong&&radio.isPlaying())){
                lastInput=0;
                tasks.execute(()->{try{h.api("activity",new JSONObject());}catch(Exception ignored){}});
            }
            browser.postDelayed(this,10000);
        }
    };
    public void onUserInteraction(){super.onUserInteraction();lastInput=SystemClock.elapsedRealtime();}
    protected void onPause(){if(page==PREPARE)details();browser.removeCallbacks(activityPulse);paused=true;pauseAudio();if(page==NEXT)details();if(page==CAST)endCast();if(pending!=null)cancelPhone();browser.removeCallbacks(poll);if(player!=null)player.finish(false);super.onPause();}
    protected void onResume(){super.onResume();paused=false;browser.postDelayed(activityPulse,10000);if(updates!=null)updates.resume();schedulePoll();browser.postDelayed(fillPosters,300);}
    protected void onDestroy(){stopAudio();if(preview!=null)preview.close();revision++;tasks.shutdown();images.shutdownNow();super.onDestroy();}
}
