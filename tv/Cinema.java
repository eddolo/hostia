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
    static final int BG=0xff071820, PANEL=0xff15333e, MINT=0xff87f1cc, TEXT=0xfff4fbfa, MUTED=0xffb2cace;
    private static final int CONNECT=1,VERIFY=2,LOGIN=3,GRID=4,DETAIL=5,PLAYER=6,WAIT=7;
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
        if(preview!=null){preview.close();preview=null;}
        revision++;page=state;
        panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(36),dp(21),dp(36),dp(18));panel.setBackgroundColor(BG);
        if(state==GRID)setContentView(panel);
        else{
            ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
            scroll.setBackgroundColor(BG);scroll.addView(panel);setContentView(scroll);
        }
        line("▶   H O S T I A    /    "+(state==GRID||state==DETAIL?"C I N E M A":"T V"),14,MINT);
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
            run("Checking the hub…",()->new Hub(address),result->{
                hub=result;
                if(hub.origin.equals(prefs.getString("address",""))&&hub.fingerprint.equals(prefs.getString("pin","")))login();
                else verify();
            },()->connect(address,true));
        });
        fields(next,input);
        button(actions,"Help",this::help);updateButton(actions);
        if(prefs.contains("address")){
            button(actions,"Forget TV pairing",()->{prefs.edit().clear().apply();connect();});
            if(retry)input.requestFocus();else{next.setFocusableInTouchMode(true);next.requestFocus();}
        }else input.requestFocus();
        line("Use a member or viewer account. For a shared TV, ask the owner for a dedicated viewer.",15,MUTED);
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
        TextView signIn=button(r,"Sign in",()->{
            String u=user.getText().toString().trim(), p=pass.getText().toString(), c=code.getText().toString().trim(), f=factor.getText().toString().trim();
            if(u.isEmpty()||p.isEmpty()){warn("Enter the account name and password.");return;}
            Hub h=hub;
            h.cookie=u.equals(prefs.getString("user",""))?prefs.getString("cookie",""):"";
            run("Signing in…",()->{
                JSONObject data=new JSONObject().put("user",u).put("password",p);
                if(!c.isEmpty())data.put("code",c);
                if(!f.isEmpty())data.put("factor",f);
                return new JSONObject(h.api("login",data)).getString("token");
            },token->{
                h.token=token;username=u;
                prefs.edit().putString("user",u).putString("cookie",h.cookie).apply();refresh();
            },this::login);
        });
        fields(signIn,user,pass,code,factor);
        button(r,"Change hub",this::connect);button(r,"Help",this::help);updateButton(r);
        line("Use the owner’s five-minute pairing code on first sign-in. Passwords are never saved.",14,MUTED);
        if(user.length()>0)pass.requestFocus();else user.requestFocus();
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
        if(player!=null){player.finish(false);player=null;}
        Hub old=hub;hub=null;library=null;selected=null;username="";query="";index=filter=0;
        covers.evictAll();loading.clear();
        if(old!=null&&!old.token.isEmpty())tasks.execute(()->{try{old.api("logout",new JSONObject());}catch(Exception ignored){}});
        connect();
    }
    private void refresh(){
        Hub h=hub;run("Finding videos…",()->new Library(h),l->{library=l;grid();},this::logout);
    }
    private void filter(int n){filter=n;query="";index=0;grid();}
    private void grid(){
        layout(GRID,"");
        LinearLayout r=row();
        TextView all=button(r,"All videos",()->filter(0));
        button(r,"Continue",()->filter(1));button(r,"Watchlist",()->filter(2));
        button(r,"Search",this::search);button(r,"Refresh",this::refresh);button(r,"Sign out",this::logout);
        if(getResources().getConfiguration().screenWidthDp<720){
            for(int j=0;j<r.getChildCount();j++){
                TextView item=(TextView)r.getChildAt(j);
                item.setTextSize(13);item.setPadding(dp(5),dp(10),dp(5),dp(10));
            }
        }
        ArrayList<Film> list=new ArrayList<>();
        for(Film f:library.all){
            if((filter==1&&f.position<=0)||(filter==2&&!f.saved))continue;
            if((f.name+" "+f.folder).toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)))list.add(f);
        }
        line((query.isEmpty()?new String[]{"All videos","Continue watching","Watchlist"}[filter]:"Results for "+query)+"   ·   "+list.size()+"     /     "+username,16,MUTED);
        if(list.isEmpty()){
            line(library.all.isEmpty()?"No videos yet. Ask the owner to share videos with this account.":"Nothing here yet. Choose All videos to browse.",18,TEXT);
            all.requestFocus();return;
        }
        GridView g=new GridView(this);g.setNumColumns(getResources().getConfiguration().screenWidthDp>=900?4:3);
        g.setVerticalSpacing(dp(10));g.setHorizontalSpacing(dp(10));
        g.setSelector(box(MINT));g.setDrawSelectorOnTop(false);
        panel.addView(g,new LinearLayout.LayoutParams(-1,0,1));
        int id=revision;
        BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return list.size();}
            public Object getItem(int i){return list.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View ignored,ViewGroup parent){
                Film film=list.get(i);FrameLayout frame=new FrameLayout(Cinema.this);
                frame.setPadding(dp(4),dp(4),dp(4),dp(4));
                frame.setLayoutParams(new AbsListView.LayoutParams(-1,dp(132)));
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
                                if(id==revision)notifyDataSetChanged();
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
                if(film.position>0)frame.addView(text("  ▶  "+Screen.time(film.position),13,MINT));
                return frame;
            }
        };
        g.setAdapter(adapter);g.setOnItemClickListener((a,v,i,k)->{index=i;selected=list.get(i);details();});
        g.requestFocus();g.setSelection(Math.min(index,list.size()-1));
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
    private void still(Film f,int id,TextView meta){
        Hub h=hub;
        // Open keys in the same order as Play. An old thumbnail must never replace a new player.
        tasks.execute(()->{
            try{
                String key=openKey(h,f);
                runOnUiThread(()->{
                    if(id!=revision||h!=hub||paused){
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
                            if(Build.VERSION.SDK_INT>=27)b=m.getScaledFrameAtTime(us,2,720,540);
                            else if((long)w*height<=2200000L)b=m.getFrameAtTime(us,2);
                            else return;
                            if(b==null)return;
                            float scale=Math.min(1f,Math.min(720f/b.getWidth(),540f/b.getHeight()));
                            Bitmap frame=Bitmap.createScaledBitmap(b,Math.max(1,Math.round(scale*b.getWidth())),Math.max(1,Math.round(scale*b.getHeight())),true);
                            runOnUiThread(()->{
                                if(id==revision&&h==hub){
                                    f.duration=duration;meta.setText(metadata(f));
                                    covers.put(f.key,frame);poster.setImageBitmap(frame);
                                }
                            });
                        }catch(Exception ignored){}finally{
                            src.close();try{m.release();}catch(Exception ignored){}
                            stopPreview(h,key);
                        }
                    });
                });
            }catch(Exception ignored){}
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
        if(!f.note.isEmpty())line(f.note,16,TEXT);
        line("OK  Pause or play      ◀ ▶  Skip 10s      ↑  Show time",13,MUTED);
    }
    private void play(int pos){
        Hub h=hub;Film film=selected;
        run("Opening video…",()->openKey(h,film),key->{
            if(paused){
                tasks.execute(()->{try{h.api("cinema/stop/"+key,new JSONObject());}catch(Exception ignored){}});
                details();return;
            }
            page=PLAYER;revision++;
            player=new Screen(this,h,film,key,pos,tasks,error->{
                player=null;details();if(error!=null)warn(error);
            });
            setContentView(player);
        },this::details);
    }
    public void onBackPressed(){
        if(page==PLAYER){player.finish(false);return;}
        if(page==DETAIL){grid();return;}
        if(page==GRID&&(filter!=0||!query.isEmpty())){filter(0);return;}
        if(page==CONNECT){super.onBackPressed();return;}
        logout();
    }
    public boolean dispatchKeyEvent(KeyEvent e){
        if(player!=null&&player.key(e))return true;
        return super.dispatchKeyEvent(e);
    }
    protected void onPause(){paused=true;if(player!=null)player.finish(false);super.onPause();}
    protected void onResume(){super.onResume();paused=false;if(updates!=null)updates.resume();}
    protected void onDestroy(){if(preview!=null)preview.close();revision++;tasks.shutdown();images.shutdownNow();super.onDestroy();}
}
