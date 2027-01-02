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
    private int page,filter,index;
    private volatile int revision;
    private String query="",username="";
    private Hub hub;
    private Library library;
    private Film selected;
    private Screen player;
    private SharedPreferences prefs;
    private Profiles profiles;
    private static final int PROFILES=21;
    private boolean adding;
    private void profiles(){
        layout(PROFILES,"Saved profiles");
        line("Anyone using this TV can open a remembered profile. Sign out on shared screens.",15,MUTED);
        LinearLayout controls=row();
        TextView back=button(controls,"Back",this::returnFromProfiles);
        button(controls,"Add profile",()->{
            SharedPreferences fresh=profiles.empty();
            if(fresh==null){warn("All eight slots are in use. Forget a profile first.");return;}
            String address=prefs.getString("address","");
            leaveProfile();adding=true;prefs=fresh;
            connect(address,false);
        });
        View focus=back;
        for(SharedPreferences slot:profiles.saved()){
            if(!slot.contains("address"))continue;
            LinearLayout r=row();
            String label=slot.getString("user","Pairing")+"    ·    "+slot.getString("address","")
                +(slot.contains("session")?"":"    ·    Sign in");
            TextView open=button(r,label,()->{
                if(slot==prefs&&library!=null){grid();return;}
                leaveProfile();adding=false;prefs=slot;
                openHub(slot.getString("address",""));
            });
            open.setSingleLine();open.setEllipsize(android.text.TextUtils.TruncateAt.END);
            open.setMaxWidth(dp(Math.max(300,getResources().getConfiguration().screenWidthDp-220)));
            button(r,"Forget",()->forget(slot));
            if(slot==prefs)focus=open;
        }
        focus.setFocusableInTouchMode(true);focus.requestFocus();
    }
    private void returnFromProfiles(){
        adding=false;
        if(library!=null){more();return;}
        prefs=profiles.active();connect();
    }
    private void leaveProfile(){
        Hub old=hub;
        boolean close=old!=null&&!old.token.isEmpty()&&(old.tunnel||!prefs.contains("session"));
        clearViewer();hub=null;retries=0;
        if(close)tasks.execute(()->{try{old.api("logout",new JSONObject());}catch(Exception ignored){}});
    }
    private void forget(SharedPreferences slot){
        new AlertDialog.Builder(this).setTitle("Forget this TV pairing?")
            .setMessage("Remove "+slot.getString("user","this profile")+" and its settings from this TV? To revoke access on the hub, use Devices.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Forget",(dialog,which)->{
                slot.edit().clear().apply();
                if(slot==prefs){leaveProfile();adding=false;}
                if(profiles.any())profiles();else connect();
            }).show();
    }
    private LinearLayout panel;
    private TextView message;
    private volatile boolean paused;
    private Updates.Check updates;
    private void updateButton(LinearLayout row){
        updates.attach(button(row,"Check for updates",()->updates.click()));
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    protected void onCreate(Bundle state){
        super.onCreate(state);
        profiles=new Profiles(this);
        prefs=profiles.active();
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
    private ImageView driveMark(){
        ImageView mark=new ImageView(this);
        mark.setImageResource(R.drawable.drives);
        return mark;
    }
    private void layout(int state,String title){
        cancelReconnect();
        cancelWait=null;
        if(lounge!=null){lounge.endTrailer();browser.removeCallbacks(lounge.motionStart);browser.removeCallbacks(lounge.fetchArt);lounge=null;}
        scanningPoster=false;attempted.clear();
        if(preview!=null){preview.close();preview=null;}
        if(browserDialog!=null)browserDialog.dismiss();
        if(musicDialog!=null){musicDialog.dismiss();musicDialog=null;}
        if(page==MUSIC){if(status!=null)status.removeCallbacks(tickAudio);musicDesk=null;status=null;}
        removal=null;cancelRemoval=null;
        headerTabs.clear();activeTab=null;contentEntry=null;
        revision++;page=state;
        panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(36),dp(21),dp(36),dp(18));panel.setBackgroundColor(BG);
        if(state==GRID)setContentView(panel);
        else{
            ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
            scroll.setBackgroundColor(BG);scroll.addView(panel);setContentView(scroll);
        }
        if(state!=GRID){
            LinearLayout brand=row();
            brand.addView(driveMark(),new LinearLayout.LayoutParams(dp(22),dp(22)));
            brand.addView(text("   H O S T I A    /    "+(state==DETAIL?"C I N E M A":"T V"),14,MINT));
        }
        if(!title.isEmpty())line(title,27,TEXT);
        message=text("",15,0xffffc497);message.setVisibility(View.GONE);panel.addView(message);
    }
    private void warn(String s){message.setText(s);message.setVisibility(View.VISIBLE);}
    private void help(){startActivity(new Intent(this,Guide.class));}
    private void connect(){
        connect(prefs.getString("address",""),false);
    }
    private EditText connect(String draft,boolean retry){
        layout(CONNECT,"Watch your own library");
        if(username.isEmpty())hub=null;
        line("Enter the address shown in the owner’s Network or Internet screen.",16,MUTED);
        line("HUB ADDRESS",13,MINT);
        EditText input=field("Enter hub IP or temporary link",draft,false);
        if(Build.VERSION.SDK_INT>=26)input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setSelectAllOnFocus(!retry);
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if(retry)input.setSelection(input.length());
        line("Home Wi-Fi uses port 47832. For direct Internet access include :47834. For a temporary Cloudflare or ngrok link, enter the HTTPS address only.",15,MUTED);
        LinearLayout actions=row();
        TextView next=button(actions,"Connect",()->{
            cancelReconnect();retries=0;
            String address=input.getText().toString();
            try{Hub.normalize(address);}catch(java.io.IOException invalid){
                warn(invalid instanceof Hub.Rejected?invalid.getMessage():"Check the IP address.");
                input.setSelectAllOnFocus(false);input.requestFocus();input.setSelection(input.length());return;
            }
            openHub(address);
        });
        fields(next,input);
        button(actions,"Find hubs",()->nearby(input));
        button(actions,"Help",this::help);updateButton(actions);
        LinearLayout saved=profiles.any()?row():null;
        if(saved!=null)button(saved,"Saved profiles",this::profiles);
        if(prefs.contains("address")&&TemporaryLink.origin(draft)==null){
            button(saved,"Forget TV pairing",()->forget(prefs));
            if(retry)input.requestFocus();else{next.setFocusableInTouchMode(true);next.requestFocus();}
        }else input.requestFocus();
        line("Use a member or viewer account. For a shared TV, ask the owner for a dedicated viewer.",15,MUTED);
        return input;
    }
    private void nearby(EditText input){
        int current=revision;
        warn("Looking for hubs… On the PC select Network → Nearby discovery → Show for 10 minutes.");
        tasks.execute(()->{
            Map<String,String> hubs=new LinkedHashMap<>();
            android.net.wifi.WifiManager.MulticastLock lock=null;
            try(java.net.MulticastSocket socket=new java.net.MulticastSocket(47833)){
                android.net.wifi.WifiManager wifi=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
                if(wifi!=null){
                    lock=wifi.createMulticastLock("HostiaDiscovery");
                    lock.acquire();
                }
                socket.joinGroup(java.net.InetAddress.getByName("239.255.47.83"));
                socket.setSoTimeout(450);
                long end=SystemClock.elapsedRealtime()+4200;
                while(SystemClock.elapsedRealtime()<end&&hubs.size()<8){
                    java.net.DatagramPacket packet=new java.net.DatagramPacket(new byte[256],256);
                    try{socket.receive(packet);}catch(java.net.SocketTimeoutException timeout){continue;}
                    if(!(packet.getAddress() instanceof java.net.Inet4Address)||!packet.getAddress().isSiteLocalAddress())continue;
                    String data=new String(packet.getData(),0,packet.getLength(),"UTF-8");
                    if(!data.startsWith("Hostia/1 "))continue;
                    String name=data.substring(9).trim();
                    if(name.isEmpty()||name.length()>48||name.matches("(?s).*[\\p{Cc}\\p{Cf}].*"))continue;
                    hubs.put(packet.getAddress().getHostAddress(),name);
                }
            }catch(Exception unavailable){}finally{if(lock!=null&&lock.isHeld())lock.release();}
            runOnUiThread(()->{
                if(current!=revision||paused||page!=CONNECT)return;
                if(hubs.isEmpty()){warn("No announcement found. Check Nearby discovery and Wi-Fi, or enter the IP address.");return;}
                connect(input.getText().toString(),true);
                warn("Choose a hub and verify its fingerprint.");
                boolean first=true;
                for(Map.Entry<String,String> item:hubs.entrySet()){
                    TextView b=button(row(),item.getValue()+"   ·   "+item.getKey(),()->openHub(item.getKey()));
                    if(first){b.setFocusableInTouchMode(true);b.requestFocus();first=false;}
                }
            });
        });
    }
    private int retries;
    // A pending retry belongs to this Connect screen and this saved viewer.
    // Backgrounding suspends it. Navigating or editing the address cancels it.
    private Runnable reconnect;
    private TextView retryNote;
    private void cancelReconnect(){
        if(reconnect==null)return;
        browser.removeCallbacks(reconnect);
        reconnect=null;
        retryNote.setVisibility(View.GONE);retryNote=null;
    }
    private void retryHome(String address){
        EditText field=connect(address,true);
        SharedPreferences saved=prefs;
        if(!saved.contains("session")||!address.equals(saved.getString("address","")))return;
        if(++retries>8){
            line("Automatic retries stopped. Check Wi-Fi, then choose Connect.",15,MUTED);
            return;
        }
        int current=revision;
        retryNote=text("Reconnecting automatically. Edit the address to stop.",15,MINT);
        panel.addView(retryNote,panel.indexOfChild(message)+1);
        reconnect=()->{
            if(paused)return;
            cancelReconnect();
            if(!isFinishing()&&!isDestroyed()&&page==CONNECT&&revision==current&&prefs==saved&&
                    saved.contains("session")&&address.equals(saved.getString("address",""))&&
                    address.contentEquals(field.getText()))openHub(address);
        };
        // A TV keyboard can commit text without sending an Activity key event.
        field.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){
                if(revision==current)cancelReconnect();
            }
            public void afterTextChanged(android.text.Editable s){}
        });
        if(!paused)browser.postDelayed(reconnect,1500L*retries);
    }
    private void openHub(String address){
        if(!username.isEmpty())clearViewer();
        String link=TemporaryLink.origin(address);
        if(link!=null){confirmTunnel(link);return;}
        SharedPreferences chosen=prefs;
        run("Checking the hub…",()->{
            Hub result=new Hub(address);
            Session.resume(chosen,result);
            return result;
        },result->{
            hub=result;
            if(!hub.origin.equals(prefs.getString("address",""))||!hub.fingerprint.equals(prefs.getString("pin",""))){
                verify();return;
            }
            if(!hub.token.isEmpty()){
                profiles.select(prefs);
                username=prefs.getString("user","");hub.cookie=prefs.getString("cookie","");
                refresh();return;
            }
            boolean expired=prefs.contains("session");
            prefs.edit().remove("session").apply();
            login();
            if(expired)warn("Session ended. Choose Request access or sign in manually.");
        },()->retryHome(address),()->connect(address,true),null);
    }
    private void confirmTunnel(String link){
        hub=null;
        layout(VERIFY,"Use a temporary link?");
        line(link,17,MINT);
        line("Confirm this exact address with the owner. Temporary links can change hands.",16,TEXT);
        line(TemporaryLink.provider(link)+" handles HTTPS and can see your viewer password, pairing code, session and media. This connection cannot verify the hub fingerprint.",16,0xffffc497);
        line("Use a dedicated viewer with a unique password. This TV will not remember the link or sign-in. TV approvals and Cast require a home network.",15,MUTED);
        Runnable back=()->connect(link,true);
        LinearLayout actions=row();
        TextView cancel=button(actions,"Cancel",back);
        cancel.setFocusableInTouchMode(true);cancel.requestFocus();
        button(actions,"Continue to viewer sign-in",()->run("Checking temporary link…",()->{
            Hub guest=new Hub(link);
            try{guest.checkTemporaryLink();}
            catch(Hub.Rejected e){throw e;}
            catch(javax.net.ssl.SSLException e){throw new Hub.Rejected("Could not verify the provider’s HTTPS connection. Check the link and TV clock.");}
            catch(java.io.IOException e){throw new Hub.Rejected("Temporary link unavailable. Ask the owner for the current link.");}
            return guest;
        },guest->{hub=guest;login();},back));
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
            SharedPreferences fresh=profiles.empty();
            if(fresh==null){warn("Go back to Saved profiles and forget an unused profile first.");return;}
            prefs=fresh;login();
        });
    }
    private void login(){
        hub=new Hub(hub);
        boolean guest=hub.tunnel;
        layout(LOGIN,guest?"Temporary viewer sign-in":"Sign in to Cinema");
        line(hub.origin,14,guest?MINT:MUTED);
        CheckBox remember=new CheckBox(this);
        TextView phone=null;
        if(guest)line("Use the viewer account and fresh pairing code from the owner. "+TemporaryLink.provider(hub.origin)+" can see your details and media.",15,0xffffc497);
        else{
            LinearLayout quick=row();
            phone=button(quick,"Request access",()->startPhone(remember.isChecked()));
            quick.addView(text("Approve on the hub or scan with a trusted phone",14,MUTED));
        }
        EditText user=field(guest?"Viewer username":"Username",guest?"":prefs.getString("user",""),false);
        EditText pass=field("Password","",true);
        EditText code=field(guest?"Fresh pairing code":"Pairing code if this TV is new","",true);
        EditText factor=field("Authenticator or recovery code if enabled","",true);
        LinearLayout r=row();
        if(guest){
            if(Build.VERSION.SDK_INT>=26)panel.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        }else{
            remember.setChecked(prefs.getBoolean("stay",hub.origin.endsWith(":47832")));
            remember.setText("Stay signed in on this TV · turn off on shared screens");
            remember.setTextColor(TEXT);remember.setTextSize(15);
            remember.setOnFocusChangeListener((v,on)->v.setBackgroundColor(on?0xff286660:Color.TRANSPARENT));
            panel.addView(remember);
        }
        TextView signIn=button(r,"Sign in",()->{
            String u=user.getText().toString().trim(), p=pass.getText().toString(), c=code.getText().toString().trim(), f=factor.getText().toString().trim();
            if(u.isEmpty()||p.isEmpty()){warn("Enter the account name and password.");return;}
            if(guest&&c.isEmpty()){warn("Ask the owner for a fresh viewer pairing code.");code.requestFocus();return;}
            Hub h=hub;
            boolean persist=!guest&&remember.isChecked();
            h.cookie=!guest&&u.equals(prefs.getString("user",""))?prefs.getString("cookie",""):"";
            run("Signing in…",()->{
                JSONObject data=new JSONObject().put("user",u).put("password",p);
                if(!c.isEmpty())data.put("code",c);
                if(!f.isEmpty())data.put("factor",f);
                String token=new JSONObject(h.api("login",data)).getString("token");
                if(guest&&!token.matches("tv-[0-9a-f]{64}"))throw new Hub.Rejected("The link did not return a Cinema viewer session.");
                h.token=token;
                if(persist)try{return Session.seal(h,u);}catch(Exception unavailable){return "";}
                return "";
            },sealed->signedIn(h,u,persist,sealed),this::login,this::connect,unused->{
                String abandoned=h.token;h.token="";
                new Thread(()->{try{h.discardSession(abandoned);}catch(Exception ignored){}},"Cancel sign-in").start();
            });
        });
        fields(signIn,user,pass,code,factor);

        button(r,"Change hub",this::connect);button(r,"Help",this::help);updateButton(r);
        if(getResources().getConfiguration().screenWidthDp<760){
            for(int i=0;i<r.getChildCount();i++){
                TextView item=(TextView)r.getChildAt(i);item.setTextSize(13);item.setPadding(dp(6),dp(9),dp(6),dp(9));
            }
        }
        line(guest?"This sign-in is temporary. Choose More → Sign out when finished.":"Use a fresh pairing code only on first sign-in. Passwords are never saved.",14,MUTED);
        if(phone!=null){phone.setFocusableInTouchMode(true);phone.requestFocus();}else user.requestFocus();
    }
    private void signedIn(Hub h,String user,boolean persist,String sealed){
        username=user;
        if(h.tunnel){refresh();return;}
        SharedPreferences target=profiles.forViewer(h.origin,h.fingerprint,user);
        if(target==null){
            logout();warn("All eight profiles are in use. Forget a profile first.");return;
        }
        // A QR grant may be for a different viewer and return no cookie.
        if(!h.cookieReturned)h.cookie=target.getString("cookie","");
        adding=false;prefs=target;
        SharedPreferences.Editor edit=prefs.edit().putString("address",h.origin).putString("pin",h.fingerprint)
            .putBoolean("stay",persist).putString("user",user).putString("cookie",h.cookie).remove("session");
        if(!sealed.isEmpty())edit.putString("session",sealed);
        else if(persist)Toast.makeText(this,"Could not store this session securely. Sign in again after restarting.",Toast.LENGTH_LONG).show();
        edit.apply();profiles.select(target);refresh();
    }
    private PhoneLogin pending;
    private void startPhone(boolean persist){
        Hub h=hub;
        if(h.tunnel){warn("TV approvals require a home network. Sign in manually.");return;}
        h.cookie=prefs.getString("cookie","");
        int side=dp(Math.max(140,Math.min(280,getResources().getConfiguration().screenHeightDp-150)));
        run("Creating QR code…",()->new PhoneLogin(h,persist,side),request->{
            if(paused){tasks.execute(request::cancel);login();return;}
            pending=request;
            layout(PHONE,request.direct?"Request access to Cinema and Music":"Sign in with your phone");
            LinearLayout pair=row();
            ImageView qr=new ImageView(this);
            qr.setImageBitmap(request.qr);qr.setContentDescription("Scan to approve this TV");
            pair.addView(qr,new LinearLayout.LayoutParams(side,side));
            LinearLayout instructions=new LinearLayout(this);instructions.setOrientation(LinearLayout.VERTICAL);
            instructions.setPadding(dp(25),0,0,0);
            pair.addView(instructions,new LinearLayout.LayoutParams(0,-2,1));
            instructions.addView(text(request.direct?"Approve on the owner dashboard":"1   Scan on the same Wi-Fi",18,TEXT));
            instructions.addView(text(request.direct?"Or scan with a phone authorized for TV approvals.":"Check the hub address and certificate before entering your details.",14,MUTED));
            instructions.addView(text(h.origin,14,MINT));
            instructions.addView(text(request.direct?"Compare these digits before approving":"2   Enter these digits on your phone",16,TEXT));
            TextView digits=text(request.digits.substring(0,3)+" "+request.digits.substring(3),30,MINT);
            digits.setTypeface(Typeface.MONOSPACE);instructions.addView(digits);
            TextView timer=text("Waiting for approval…",14,MUTED);instructions.addView(timer);
            TextView back=button(row(),"Cancel",this::cancelPhone);back.setFocusableInTouchMode(true);back.requestFocus();
            pollPhone(request,timer);
        },this::login,this::login,request->new Thread(request::cancel,"Cancel TV request").start());
    }
    private void cancelPhone(){
        PhoneLogin q=pending;pending=null;
        if(q!=null)tasks.execute(q::cancel);
        login();
    }
    private void pollPhone(PhoneLogin q,TextView timer){
        if(q!=pending||isDestroyed())return;
        long remaining=q.until-SystemClock.elapsedRealtime();
        if(remaining<=0){cancelPhone();warn("QR code expired. Choose Request access again.");return;}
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
    private Runnable cancelWait;
    private <T> void run(String label,Job<T> job,Done<T> done,Runnable recover){
        run(label,job,done,recover,recover,null);
    }
    private <T> void run(String label,Job<T> job,Done<T> done,Runnable recover,Runnable cancel,Done<T> discard){
        layout(WAIT,label);int id=revision;
        Hub source=hub;
        String user=username,token=source==null?"":source.token;
        cancelWait=cancel;
        if(cancel!=null)button(row(),"Cancel",cancel);
        tasks.execute(()->{
            try{
                T value=job.call();
                runOnUiThread(()->{
                    if(id==revision){cancelWait=null;done.accept(value);}
                    else if(discard!=null)discard.accept(value);
                });
            }catch(Exception e){
                if(e instanceof Hub.Rejected&&((Hub.Rejected)e).expired&&!user.isEmpty()&&
                    !hasSession(source,user,token))return;
                String error=e instanceof Hub.Rejected?e.getMessage():
                    source!=null&&source.tunnel?"Temporary connection unavailable. Check the link and viewer access with the owner.":
                    e instanceof java.net.SocketTimeoutException?"Hub timed out. Check the same home network and allow Hostia in the PC firewall.":
                    e instanceof java.net.ConnectException?"Cannot reach the hub. Check the address and start Network sharing.":
                    e instanceof javax.net.ssl.SSLException?"Secure connection failed. Check TV updates and reconnect to verify the hub certificate.":
                    e instanceof java.security.GeneralSecurityException?"Certificate check failed. Check the TV date and time and reconnect.":
                    "Check the hub address, sharing and network. ("+e.getClass().getSimpleName()+")";
                runOnUiThread(()->{if(id==revision){cancelWait=null;recover.run();warn(error);}});
            }
        });
    }
    // Check status before treating a denied resource as a revoked session. A hub
    // restart can restore a remembered viewer here. Network failures are transient.
    private boolean hasSession(Hub source,String user,String token){
        try{
            JSONObject status=source.get("status");
            if(!"hostia-hub".equals(status.optString("service"))||!status.has("profile"))return true;
            JSONObject profile=status.optJSONObject("profile");
            if(profile!=null&&user.equals(profile.optString("user")))return true;
        }catch(Exception offline){return true;}
        runOnUiThread(()->{
            if(isDestroyed()||source!=hub||!token.equals(source.token)||!user.equals(username))return;
            clearViewer();retries=0;
            source.token="";
            if(source.tunnel){
                confirmTunnel(source.origin);
                warn("Session ended. Check the link and ask the owner for a fresh pairing code.");return;
            }
            prefs.edit().remove("session").apply();
            login();warn("Session ended. Choose Request access or sign in manually.");
        });
        return false;
    }
    private volatile int viewerGeneration;
    private void clearViewer(){
        viewerGeneration++;
        if(page==CAST)endCast();
        if(player!=null){player.finish(false);player=null;}
        if(status!=null)status.removeCallbacks(tickAudio);
        browser.removeCallbacks(poll);
        at=0;lastInput=0;seriesFilter="";songVolume=1;
        showingSettings=resumeVideo=false;
        Arrays.fill(shelfTop,0);Arrays.fill(shelfKey,"");Arrays.fill(shelfQuery,"");returnToShelf=false;albumMode=0;
        stopAudio();playlist.clear();lastFolder=folder=album=musicQuery=musicError="";offset=0;repeatSong=likedOnly=false;status=null;
        featured=null;backdrop=null;queue=null;retain="";cards=null;poster=null;
        library=null;selected=null;username="";query="";index=filter=0;shelfName=homeKey="";returnToTile=lostContact=false;
        temporaryPlayback.clear();
        covers.evictAll();loading.clear();
    }
    private void logout(){
        clearViewer();retries=0;
        Hub old=hub;hub=null;
        if(old!=null&&!old.tunnel)prefs.edit().remove("session").apply();
        if(old!=null&&!old.token.isEmpty())tasks.execute(()->{try{old.api("logout",new JSONObject());}catch(Exception ignored){}});
        connect();
    }
    private String libraryStatus(Library source){
        if(source==null)return "";
        if(source.scanning)return "Scanning linked folder";
        if(source.offline)return "Linked folder offline";
        if(source.partial)return "Some files skipped";
        return "";
    }
    private String libraryHelp(){
        if(library.scanning)return "Scanning linked folder. Wait a moment, then choose Refresh.";
        if(library.offline)return "Linked folder offline. Reconnect the drive on the hub, then choose Refresh.";
        if(library.partial)return "Some files skipped. Check the linked folder on the hub, then choose Refresh.";
        return "";
    }
    private void replaceLibrary(Library next){
        String notice=libraryStatus(next);
        if(!notice.isEmpty()&&!notice.equals(libraryStatus(library)))
            Toast.makeText(this,notice,Toast.LENGTH_SHORT).show();
        if(!next.configured){
            Arrays.fill(shelfTop,0);Arrays.fill(shelfKey,"");Arrays.fill(shelfQuery,"");
            album=musicQuery=folder=query=seriesFilter=retain=lastFolder=shelfName=homeKey="";
            likedOnly=returnToShelf=returnToTile=false;albumMode=filter=index=offset=0;
        }else if(next.online&&!next.scanning&&!next.partial&&!album.isEmpty()&&
                (albumMode==Library.MusicIndex.PLAYLISTS?!next.playlists.containsKey(album):next.music.group(albumMode,album)==null)){
            album="";returnToShelf=false;
        }
        if(library!=null){
            if(next.configured)next.music.restore(library.music);
            int cursor=Library.MusicIndex.reconcile(playlist,at,next.songs);
            if(cursor<0){stopAudio();at=0;musicError="The playing song is no longer available. Choose another song.";}
            else at=cursor;
            // A file can keep its id when a cover changes.
            covers.evictAll();
        }
        library=next;retries=0;reachability(true);
    }
    private void acceptLibrary(Library next){
        replaceLibrary(next);
        if(!temporary()&&next.online&&!next.scanning&&!next.partial){
            Set<String> known=prefs.getStringSet("knownVideos",null);
            HashSet<String> keys=new HashSet<>();
            ArrayList<String> fresh=new ArrayList<>();
            for(Film f:library.all){
                keys.add(f.key);
                if(known!=null&&!known.contains(f.key)&&fresh.size()<20)fresh.add(f.key);
            }
            if(!keys.equals(known)){
                for(String key:prefs.getString("recentVideos","").split(",")){
                    if(fresh.size()<20&&keys.contains(key)&&!fresh.contains(key))fresh.add(key);
                }
                prefs.edit().putStringSet("knownVideos",keys).putString("recentVideos",android.text.TextUtils.join(",",fresh)).apply();
            }
        }
        grid();
    }
    private void refresh(){
        Hub h=hub;
        if(library==null&&h.tunnel){
            run("Finding videos…",()->new Library(h),this::acceptLibrary,this::logout);
            return;
        }
        Runnable cancel=library==null?()->connect(h.origin,true):this::grid;
        run("Finding videos…",()->new Library(h),this::acceptLibrary,
            library==null?()->retryHome(h.origin):this::grid,cancel,null);
    }
    private void filter(int n){filter=n;query="";index=0;retain="";grid();}
    private boolean lostContact,returnToTile;
    private void reachability(boolean connected){
        if(lostContact==!connected)return;
        lostContact=!connected;
        Toast.makeText(this,connected?"Hub reconnected":"Hub unavailable. Keeping your place and retrying…",Toast.LENGTH_SHORT).show();
    }
    private final Handler browser=new Handler(Looper.getMainLooper());
    private GridView cards;
    private final Runnable poll=new Runnable(){
        public void run(){
            if(page!=GRID||paused||isDestroyed())return;
            int id=revision;
            Hub source=hub;
            String user=username,token=source.token;
            Library shown=library;
            tasks.execute(()->{
                Library next=null;boolean reached=false;
                try{
                    next=Library.load(source,shown);
                    reached=true;
                }catch(Hub.Rejected denied){
                    if(denied.expired&&!hasSession(source,user,token))return;
                }catch(Exception ignored){}
                Library updated=next;boolean connected=reached;
                runOnUiThread(()->{
                    if(page!=GRID||revision!=id||paused||isDestroyed())return;
                    reachability(connected);
                    if(updated!=null&&removal==null){
                        if(cards!=null&&cards.hasFocus()){
                            Film choice=(Film)cards.getSelectedItem();
                            if(choice!=null)retain=choice.key;
                        }
                        View focused=getCurrentFocus();
                        acceptLibrary(updated);
                        if(focused instanceof Category)focusTab(((Category)focused).getText().toString());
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
    private android.media.AudioTrack castSound;
    private long samplesWritten;
    private volatile int correction;
    // Read the playback head when a packet arrives. An earlier write can
    // already have drained, especially when a tab is still or Wi-Fi stalls.
    private synchronized int queuedSoundMs(){
        if(castSound==null)return 0;
        try{
            long played=castSound.getPlaybackHeadPosition()&0xffffffffL;
            return (int)Math.min(180,Math.max(0,samplesWritten-played)/24);
        }catch(IllegalStateException ignored){return 0;}
    }
    private synchronized void stopSound(){
        samplesWritten=0;
        if(castSound!=null){try{castSound.pause();castSound.flush();}catch(Exception ignored){}castSound.release();castSound=null;}
    }
    private synchronized int tabSound(byte[] bytes,int offset,int count){
        try{
            if(castSound!=null){
                long played=castSound.getPlaybackHeadPosition()&0xffffffffL;
                if(played>0&&samplesWritten-played>Math.max(3840,castSound.getBufferSizeInFrames()-512))stopSound();
            }
            if(castSound==null){
                int size=android.media.AudioTrack.getMinBufferSize(24000,4,2);
                if(size<=0)return -1;
                castSound=new android.media.AudioTrack(3,24000,4,2,Math.max(size,6144),android.media.AudioTrack.MODE_STREAM);
                castSound.play();
            }
            int n=castSound.write(bytes,offset,count,android.media.AudioTrack.WRITE_NON_BLOCKING);
            if(n<0){stopSound();return -1;}
            samplesWritten+=n/2;
            return n;
        }catch(Exception ignored){stopSound();return -1;}
    }
    private void audioOptions(){
        String desc=correction==0?"Automatic":(correction>0?"Picture delayed ":"Sound delayed ")+Math.abs(correction)+" ms";
        pointerMenu=new AlertDialog.Builder(this).setTitle("Cast sync · "+desc)
            .setItems(new String[]{"Sound is late · delay picture 50 ms","Sound is early · delay sound 50 ms","Reset to automatic","Done"},(d,i)->{
                if(i==3)return;
                correction=i==2?0:Math.max(-500,Math.min(500,correction+(i==0?50:-50)));
                prefs.edit().putInt("castSync",correction).apply();
                if(activeCast!=null)activeCast.flush();
                Toast.makeText(this,correction==0?"Automatic sync":(correction>0?"Picture delayed ":"Sound delayed ")+Math.abs(correction)+" ms",Toast.LENGTH_SHORT).show();
            }).show();
    }
    private RemoteBrowser remoteBrowser;
    private CastStream activeCast;
    private CastControls.Commands mirrorCommands;
    private String receiver;
    private boolean mirroring;
    private CastControls controls=CastControls.LEGACY;
    private long nextNotice;
    private void castNotice(String message){
        long now=SystemClock.elapsedRealtime();
        if(now<nextNotice)return;
        nextNotice=now+3000;
        Toast.makeText(this,message,Toast.LENGTH_LONG).show();
    }
    private void playbackMenu(){
        boolean enabled=controls.enabled;
        String[] labels=enabled?new String[]{"Play / Pause","Back 10 seconds","Forward 10 seconds","Mute / Unmute","Scroll up","Scroll down","Audio sync","End Cast"}:new String[]{"Audio sync","End Cast"};
        String[] actions={"play","previous10","next10","mute","up","down"};
        pointerMenu=new AlertDialog.Builder(this).setTitle(controls.message).setItems(labels,(d,i)->{
            if(i==labels.length-1)endCast();
            else if(i==labels.length-2)audioOptions();
            else mirrorSend(actions[i],"");
        }).show();
    }
    private boolean pointer,heldPointer=true;
    private final CastControls.Cursor castCursor=new CastControls.Cursor();
    private Dialog pointerMenu;
    private void pointerMode(boolean on){
        if(pointer==on)return;
        pointer=on;heldPointer=true;
        if(activeCast!=null)activeCast.view.feedback(false);
        if(pointerMenu!=null){pointerMenu.dismiss();pointerMenu=null;}
        if(on){
            castCursor.centre();
            mirrorSend("move","");
            Toast.makeText(this,"Arrows move · OK clicks · Hold OK for options · Rewind and fast-forward scroll",Toast.LENGTH_LONG).show();
        }
    }
    private void mirrorSend(String action,String text){
        if(receiver==null||!mirroring)return;
        if(!controls.enabled){castNotice(controls.message);return;}
        if(mirrorCommands==null)return;
        Hub source=hub;String endpoint=receiver.replace("cast/view/","cast/input/");
        int x=castCursor.x,y=castCursor.y;
        boolean move=action.equals("move");
        if(activeCast!=null&&pointer&&(move||action.equals("hide")))activeCast.view.feedback(move);
        CastControls.Commands commands=mirrorCommands;
        boolean accepted=commands.submit(move,()->{
            try{source.api(endpoint,new JSONObject().put("action",action).put("x",x).put("y",y).put("text",text));}
            catch(Exception ex){if(!move)runOnUiThread(()->{if(commands==mirrorCommands)castNotice(controls.enabled?"Command failed. Check the shared tab on the PC.":controls.message);});}
        });
        if(!accepted&&!move)castNotice("Remote busy. Try again.");
    }
    private void pointerOptions(){
        String[] labels={"Play / Pause","Back 10 seconds","Forward 10 seconds","Mute / Unmute","Scroll up","Scroll down","Centre pointer","Hide pointer","Fill selected search box","Audio sync","End Cast"};
        String[] ops={"play","previous10","next10","mute","up","down","move","hide"};
        pointerMenu=new AlertDialog.Builder(this).setTitle("Hostia · Shared page")
            .setItems(labels,(d,i)->{
                if(i==10){endCast();return;}
                if(i==9){audioOptions();return;}
                if(i==8){
                    EditText field=new EditText(this);field.setSingleLine(true);field.setSaveEnabled(false);
                    field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(120)});
                    field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                    pointerMenu=new AlertDialog.Builder(this).setTitle("Fill selected search box").setView(field)
                        .setPositiveButton("Fill",(dlg,v)->mirrorSend("search",field.getText().toString())).setNegativeButton("Cancel",null).show();
                    field.requestFocus();pointerMenu.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
                    return;
                }
                if(i==6)castCursor.centre();
                mirrorSend(ops[i],"");
            }).show();
    }
    private boolean mirrorKey(KeyEvent e){
        if(!mirroring||receiver==null||page!=CAST)return false;
        int key=e.getKeyCode(),repeat=e.getRepeatCount();
        boolean down=e.getAction()==KeyEvent.ACTION_DOWN;
        if(pointer){
            if(key==KeyEvent.KEYCODE_MENU){if(down&&repeat==0)pointerOptions();return true;}
            if(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER){
                if(down&&repeat==0)heldPointer=false;
                if(down&&repeat>=4&&!heldPointer){heldPointer=true;pointerOptions();}
                if(e.getAction()==KeyEvent.ACTION_UP&&!heldPointer&&!e.isCanceled())mirrorSend("click","");
                if(!down)heldPointer=true;
                return true;
            }
            if(key>=KeyEvent.KEYCODE_DPAD_UP&&key<=KeyEvent.KEYCODE_DPAD_RIGHT){
                if(down){
                    String op=castCursor.move(key==KeyEvent.KEYCODE_DPAD_LEFT?-1:key==KeyEvent.KEYCODE_DPAD_RIGHT?1:0,
                        key==KeyEvent.KEYCODE_DPAD_UP?-1:key==KeyEvent.KEYCODE_DPAD_DOWN?1:0,repeat,e.getEventTime());
                    if(op!=null)mirrorSend(op,"");
                }
                return true;
            }
        }
        String action;
        switch(key){
        case KeyEvent.KEYCODE_MEDIA_PLAY:case KeyEvent.KEYCODE_MEDIA_PAUSE:case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
        case KeyEvent.KEYCODE_ENTER:case KeyEvent.KEYCODE_DPAD_CENTER:action="play";break;
        case KeyEvent.KEYCODE_DPAD_LEFT:case KeyEvent.KEYCODE_MEDIA_REWIND:action=pointer?"up":"previous10";break;
        case KeyEvent.KEYCODE_DPAD_RIGHT:case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:action=pointer?"down":"next10";break;
        case KeyEvent.KEYCODE_PAGE_UP:case KeyEvent.KEYCODE_DPAD_UP:action="up";break;
        case KeyEvent.KEYCODE_PAGE_DOWN:case KeyEvent.KEYCODE_DPAD_DOWN:action="down";break;
        case KeyEvent.KEYCODE_MENU:
            if(down&&repeat==0)playbackMenu();
            return true;
        default:return false;
        }
        boolean scroll=action.equals("up")||action.equals("down");
        if(down&&(scroll?castCursor.scroll(repeat,e.getEventTime()):repeat==0))mirrorSend(action,"");
        return true;
    }
    private void releaseReceiver(Hub source,String path){
        if(path!=null&&!tasks.isShutdown())tasks.execute(()->{
            try{source.fetch(path,new JSONObject());}catch(Exception ignored){}
        });
    }
    private void endCast(){
        if(activeCast!=null){activeCast.close();activeCast=null;}
        if(mirrorCommands!=null){mirrorCommands.close();mirrorCommands=null;}
        if(remoteBrowser!=null){remoteBrowser.release();remoteBrowser=null;}
        Hub source=hub;String path=receiver;receiver=null;mirroring=false;pointerMode(false);if(pointerMenu!=null){pointerMenu.dismiss();pointerMenu=null;}
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        releaseReceiver(source,path);
        grid();
    }
    private void cast(){
        if(hub.tunnel){warn("Cast requires a home network connection.");return;}
        pauseAudio();
        controls=CastControls.LEGACY;nextNotice=0;
        layout(CAST,"");
        int id=revision;
        Hub source=hub;
        gap(panel,18);
        LinearLayout body=castPanel();
        TextView code=heading("Connecting…",18);code.setTextColor(MINT);body.addView(code);
        body.addView(text("On your PC, open Cinema → More → Hostia Cast.",15,TEXT));
        gap(panel,14);
        LinearLayout steps=row();steps.setGravity(Gravity.TOP);
        LinearLayout tab=stack(steps);surface(tab);
        tab.addView(heading("Browser tab",18));
        tab.addView(text("Select this TV and choose a tab on your PC. Include tab audio for sound, then confirm Share.",15,MUTED));
        gap(steps,12);
        LinearLayout window=stack(steps);surface(window);
        window.addView(heading("Window",18));
        window.addView(text("Share a whole browser window. Every tab you switch to in that window appears here.",15,MUTED));
        gap(panel,10);
        line("Select this TV within ten minutes. During a cast, press Menu for controls.",15,MUTED);
        line("For clicks and scrolling, enable Page pointer in Cast Remote on your PC.",15,MUTED);
        button(row(),"Back",this::endCast).requestFocus();
        tasks.execute(()->{
            try{
                String digits=new JSONArray("["+source.api("cast/ready",new JSONObject())+"]").getString(0);
                if(!digits.matches("[a-f0-9]{32}"))throw new Exception();
                String path="cast/view/"+digits;
                runOnUiThread(()->{
                    if(revision!=id||paused){releaseReceiver(source,path);return;}
                    receiver=path;code.setText("Ready · "+username+" · no Cast code needed");
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    correction=prefs.getInt("castSync",0);
                    activeCast=new CastStream(id,source,path);
                    activeCast.start();
                });
            }catch(Exception e){runOnUiThread(()->{
                if(revision!=id)return;
                code.setTextSize(20);
                code.setText(e instanceof Hub.Rejected?"Check paired home sharing and TV access on the hub.":"Could not reach the hub. Check Wi-Fi and try again.");
                button(row(),"Try again",this::cast).requestFocus();
            });}
        });
    }
    // A small local target gives immediate feedback until the page cursor in
    // the returned image catches up. Map into the picture, excluding letterboxing.
    private final class MirrorView extends ImageView {
        private final Paint target=new Paint(Paint.ANTI_ALIAS_FLAG);
        private long until;
        private final Runnable fade=this::invalidate;
        MirrorView(){super(Cinema.this);setScaleType(ScaleType.FIT_CENTER);setBackgroundColor(Color.BLACK);}
        void feedback(boolean show){
            removeCallbacks(fade);
            until=show?SystemClock.elapsedRealtime()+180:0;
            if(show)postDelayed(fade,185);
            invalidate();
        }
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);
            Drawable d=getDrawable();
            if(!pointer||d==null||SystemClock.elapsedRealtime()>=until)return;
            float w=d.getIntrinsicWidth(),h=d.getIntrinsicHeight();
            if(w<=0||h<=0)return;
            float scale=Math.min(getWidth()/w,getHeight()/h);
            float x=(getWidth()-w*scale)/2+castCursor.x*(w*scale-1)/1279;
            float y=(getHeight()-h*scale)/2+castCursor.y*(h*scale-1)/719;
            target.setColor(Color.BLACK);canvas.drawCircle(x,y,dp(6),target);
            target.setColor(MINT);canvas.drawCircle(x,y,dp(4),target);
        }
    }

    private void mirrorControls(CastControls state,boolean usePointer){
        boolean acquired=!mirroring;
        mirroring=true;
        if(acquired||controls!=state){
            boolean lost=controls==CastControls.CONNECTED||controls==CastControls.POINTER;
            controls=state;
            if(mirrorCommands!=null)mirrorCommands.close();
            mirrorCommands=state.enabled?new CastControls.Commands(tasks,SystemClock::elapsedRealtime):null;
            if(pointerMenu!=null){pointerMenu.dismiss();pointerMenu=null;}
            if((lost&&!state.enabled)||state==CastControls.EXPIRED||state==CastControls.CONNECTED)
                castNotice(state.message);
        }
        pointerMode(state==CastControls.LEGACY?usePointer:state==CastControls.POINTER);
    }

    // One reader, one audio clock and at most one JPEG being decoded or awaiting
    // the UI. Slow rendering must not hold up sound, input, or the next GET.
    private final class CastStream {
        final int id;
        final Hub source;
        final String path;
        final MirrorView view=new MirrorView();
        final ExecutorService workers=Executors.newFixedThreadPool(3);
        final CastTiming timing=new CastTiming();
        volatile boolean closed;
        int generation;
        boolean drawing;
        CastStream(int id,Hub source,String path){
            this.id=id;this.source=source;this.path=path;
            timing.reset(correction);
        }
        void start(){workers.execute(this::read);workers.execute(this::play);}
        boolean current(){return !closed&&activeCast==this&&revision==id&&page==CAST&&!paused;}
        synchronized void flush(){
            generation++;
            timing.reset(correction);
            stopSound();
            notifyAll();
        }
        synchronized void close(){
            closed=true;
            workers.shutdownNow();
            flush();
            view.feedback(false);
            view.setImageDrawable(null);
        }
        void fail(String reason){
            runOnUiThread(()->{
                if(!current())return;
                endCast();
                Toast.makeText(Cinema.this,reason,Toast.LENGTH_LONG).show();
            });
        }
        void read(){
            int failures=0;
            long lastReply=SystemClock.elapsedRealtime();
            boolean started=false,interactive=false,lastPointer=false,reported=false;
            CastControls previous=null;
            try{
                while(!closed){
                    String[] status={null};
                    byte[] data;
                    try{
                        data=source.fetch(path,null,value->status[0]=value);
                    }catch(Hub.Rejected | javax.net.ssl.SSLHandshakeException | javax.net.ssl.SSLPeerUnverifiedException e){
                        throw e;
                    }catch(java.io.IOException e){
                        int delay=CastTiming.retryDelay(++failures,SystemClock.elapsedRealtime()-lastReply);
                        if(closed)return;
                        if(delay<0)throw e;
                        if(failures==1){
                            synchronized(this){if(closed)return;flush();}
                            previous=null;
                            runOnUiThread(()->{
                                if(!current())return;
                                castNotice("Cast interrupted. Reconnecting…");
                                if(mirroring)mirrorControls(CastControls.DISCONNECTED,false);
                                if(remoteBrowser!=null)remoteBrowser.suspendInput(true);
                            });
                        }
                        Thread.sleep(delay);
                        continue;
                    }
                    if(closed)return;
                    failures=0;
                    lastReply=SystemClock.elapsedRealtime();
                    CastTiming.Packet packet=data.length==0?null:new CastTiming.Packet(data);
                    if(packet!=null){
                        if(started&&interactive!=packet.browser)throw new IllegalArgumentException();
                        started=true;interactive=packet.browser;
                    }
                    if(started&&!interactive&&(packet!=null||status[0]!=null)){
                        CastControls state=CastControls.frameStatus(status[0],reported);
                        if(status[0]!=null)reported=true;
                        boolean point=packet==null?lastPointer:packet.pointer;
                        if(state!=previous||point!=lastPointer){
                            previous=state;lastPointer=point;
                            runOnUiThread(()->{if(current())mirrorControls(state,point);});
                        }
                    }
                    if(packet!=null){
                        synchronized(this){
                            if(closed)return;
                            timing.put(data,packet.offset,packet.pcm,SystemClock.elapsedRealtime(),queuedSoundMs());
                            notifyAll();
                        }
                    }
                    if(!started)Thread.sleep(250);
                    else if(interactive)Thread.sleep(30);
                    else if(packet==null)Thread.sleep(8);
                }
            }catch(InterruptedException ignored){
                Thread.currentThread().interrupt();
            }catch(Hub.Rejected e){
                fail(e.expired?"Cast access ended. Check sharing and your TV sign-in.":"Cast ended. Open Cast again to reconnect.");
            }catch(javax.net.ssl.SSLHandshakeException|javax.net.ssl.SSLPeerUnverifiedException e){
                fail("Secure connection failed. Verify the hub fingerprint before reconnecting.");
            }catch(IllegalArgumentException e){
                fail("Invalid Cast frame. Stop sharing and choose the tab again.");
            }catch(Exception e){
                fail("Cast disconnected. Check Wi-Fi and open Cast again.");
            }
        }
        void play(){
            try{
                synchronized(this){
                    while(!closed){
                        long now=SystemClock.elapsedRealtime();
                        long delay=timing.play(now,Cinema.this::tabSound);
                        if(!drawing){
                            CastTiming.Frame frame=timing.picture(now);
                            if(frame!=null){
                                drawing=true;
                                int epoch=generation;
                                workers.execute(()->decode(frame,epoch));
                            }else delay=Math.min(delay,timing.pictureWait(now));
                        }
                        if(delay==Long.MAX_VALUE)wait();
                        else wait(Math.max(1,delay));
                    }
                }
            }catch(InterruptedException ignored){
                Thread.currentThread().interrupt();
            }
        }
        void decode(CastTiming.Frame frame,int epoch){
            try{
                byte[] jpeg=frame.data;
                int length=jpeg.length-frame.offset;
                BitmapFactory.Options size=new BitmapFactory.Options();size.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(jpeg,frame.offset,length,size);
                if(size.outWidth<1||size.outHeight<1||size.outWidth>1280||size.outHeight>720)throw new IllegalArgumentException();
                Bitmap image=BitmapFactory.decodeByteArray(jpeg,frame.offset,length);
                if(image==null)throw new IllegalArgumentException();
                runOnUiThread(()->{
                    synchronized(this){
                        drawing=false;
                        notifyAll();
                        if(!current()||epoch!=generation){image.recycle();return;}
                    }
                    if(frame.offset==4){
                        if(remoteBrowser==null){
                            remoteBrowser=new RemoteBrowser(Cinema.this,source,tasks,path,Cinema.this::endCast);
                            setContentView(remoteBrowser);remoteBrowser.requestFocus();
                        }
                        remoteBrowser.setImageBitmap(image);
                        remoteBrowser.suspendInput(false);
                    }else{
                        if(view.getParent()==null)setContentView(view);
                        view.setImageBitmap(image);
                    }
                });
            }catch(RuntimeException e){
                fail("Could not display a Cast frame. Stop sharing and choose the tab again.");
            }
        }
    }
    private String folder="";
    private String lastFolder="";
    private void folders(){
        Map<String,Integer> labels=new TreeMap<>();
        for(Film f:library.all){
            String path=f.folder.isEmpty()?"Linked folder":f.folder;
            labels.put(path,labels.getOrDefault(path,0)+1);
        }
        collections(labels,false);
    }
    private void collections(Map<String,Integer> labels,boolean episodes){
        layout(DETAIL,"");selected=null;showingSettings=false;
        panel.removeAllViews();panel.setPadding(dp(28),0,dp(28),dp(18));
        String heading=episodes?"Series":"Folders";
        libraryHeader(heading,28);panel.addView(message);
        LinearLayout top=row();
        TextView title=text(heading,28,TEXT);title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView all=button(top,episodes?"All episodes":"All videos",()->{
            if(episodes){seriesFilter="";filter(5);}else{lastFolder="";filter(4);}
        });
        if(labels.isEmpty())line(episodes?"Name episodes like Coast S01E02 to group them by season.":"Add videos to your linked Cinema folder to see them here.",16,MUTED);
        if(labels.isEmpty()){contentEntry=all;if(!openingTab)all.requestFocus();return;}
        // The surrounding ScrollView would otherwise measure all the cards at once.
        ((ViewGroup)panel.getParent()).removeView(panel);setContentView(panel);
        ArrayList<String> keys=new ArrayList<>(labels.keySet());
        GridView grid=new GridView(this);
        int columns=getResources().getConfiguration().screenWidthDp>=1100?4:3;
        grid.setNumColumns(columns);bindGridHeader(grid,columns);
        grid.setHorizontalSpacing(dp(10));grid.setVerticalSpacing(dp(10));
        grid.setVerticalScrollBarEnabled(false);
        GradientDrawable ring=box(0x1894f4d4);ring.setStroke(dp(3),MINT);
        grid.setSelector(ring);grid.setDrawSelectorOnTop(true);
        panel.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
        grid.setAdapter(new BaseAdapter(){
            public int getCount(){return keys.size();}
            public Object getItem(int i){return keys.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int position,View recycled,ViewGroup parentView){
                String path=keys.get(position);
                int split=Math.max(path.lastIndexOf('/'),path.lastIndexOf((char)92));
                String unit=episodes?"episode":"video";
                String countLabel=labels.get(path)+" "+unit+(labels.get(path)==1?"":"s");
                String folderLabel=episodes?"Series":split<0?"Cinema":path.substring(0,split);
                if(recycled!=null){
                    TextView[] fields=(TextView[])recycled.getTag();
                    fields[0].setText(countLabel);fields[1].setText(path.substring(split+1));fields[2].setText(folderLabel);
                    return recycled;
                }
                LinearLayout card=new LinearLayout(Cinema.this);card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(16),dp(13),dp(16),dp(13));
                int[] colors={0xff223661,0xff244940,0xff483052,0xff254356,0xff533636,0xff39426a};
                GradientDrawable backdrop=new GradientDrawable(GradientDrawable.Orientation.TR_BL,
                    new int[]{colors[position%colors.length],0xff12191e});
                backdrop.setCornerRadius(dp(12));card.setBackground(backdrop);
                LinearLayout info=new LinearLayout(Cinema.this);info.setGravity(Gravity.CENTER_VERTICAL);
                card.addView(info);
                View icon=new View(Cinema.this){
                    protected void onDraw(Canvas c){
                        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);paint.setColor(MINT);
                        c.scale(getWidth()/32f,getHeight()/28f);
                        if(episodes){
                            c.drawRoundRect(4,0,28,3,1,1,paint);c.drawRoundRect(0,6,32,27,3,3,paint);
                            Path play=new Path();play.moveTo(12,11);play.lineTo(22,16);play.lineTo(12,22);play.close();
                            paint.setColor(BG);c.drawPath(play,paint);
                        }else{
                            c.drawRoundRect(0,2,14,14,3,3,paint);c.drawRoundRect(0,6,32,26,3,3,paint);
                            paint.setColor(0xff56b8a8);c.drawRect(0,9,32,11,paint);
                        }
                    }
                };
                info.addView(icon,new LinearLayout.LayoutParams(dp(30),dp(27)));
                TextView count=text(countLabel,14,MUTED);
                count.setGravity(Gravity.END);info.addView(count,new LinearLayout.LayoutParams(0,-2,1));
                TextView name=text(path.substring(split+1),18,TEXT);name.setTypeface(Typeface.DEFAULT_BOLD);
                TextView parent=text(folderLabel,13,MUTED);
                for(TextView t:new TextView[]{parent,name}){
                    t.setSingleLine();t.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
                    card.addView(t,new LinearLayout.LayoutParams(-1,-2));
                }

                card.setTag(new TextView[]{count,name,parent});return card;
            }
        });
        grid.setOnItemClickListener((p,v,i,k)->{
            String path=keys.get(i);
            if(episodes){seriesFilter=path;filter(5);}else{lastFolder=folder=path;filter(3);}
        });
        if(!openingTab){grid.setFocusableInTouchMode(true);grid.requestFocus();}
        grid.setSelection(Math.max(0,keys.indexOf(episodes?seriesFilter:lastFolder)));
    }
    private ImageView backdrop;
    private TextView heroName,heroMeta;
    private Film featured;
    private int browseHeight(){return getResources().getConfiguration().screenHeightDp;}
    private int headerHeight(){return Math.max(42,Math.min(56,browseHeight()/12));}
    private int stripHeight(){return Math.max(61,Math.min(98,browseHeight()/7));}
    private void spotlight(String section){
        FrameLayout hero=new FrameLayout(this);
        panel.addView(hero,new LinearLayout.LayoutParams(-1,dp(stripHeight())));
        hero.setBackground(box(PANEL));hero.setClipToOutline(true);
        backdrop=new ImageView(this);backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(backdrop,new FrameLayout.LayoutParams(-1,-1));
        View shade=new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xff112c32,0xfa102630,0xbf081d28,0x30070f12}));
        hero.addView(shade);
        LinearLayout labels=new LinearLayout(this);labels.setOrientation(LinearLayout.VERTICAL);labels.setGravity(Gravity.CENTER_VERTICAL);
        labels.setPadding(dp(14),0,0,0);
        heroName=text("",Math.min(33,stripHeight()/3),TEXT);heroName.setTypeface(Typeface.DEFAULT_BOLD);heroName.setLetterSpacing(-.03f);
        heroName.setSingleLine();heroName.setEllipsize(android.text.TextUtils.TruncateAt.END);heroName.setPadding(0,0,0,0);
        heroMeta=text("",browseHeight()<600?13:16,MINT);heroMeta.setSingleLine();heroMeta.setPadding(0,dp(2),0,0);
        labels.addView(heroName);labels.addView(heroMeta);
        hero.addView(labels,new FrameLayout.LayoutParams(dp(getResources().getConfiguration().screenWidthDp*7/10),-1));
        TextView badge=text(section,browseHeight()<600?13:15,TEXT);
        badge.setPadding(dp(10),dp(5),dp(10),dp(5));badge.setBackground(box(0xd0061519));badge.setSingleLine();
        badge.setMaxWidth(dp(getResources().getConfiguration().screenWidthDp/5));badge.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams corner=new FrameLayout.LayoutParams(-2,-2,Gravity.END|Gravity.CENTER_VERTICAL);
        corner.rightMargin=dp(14);hero.addView(badge,corner);
        featured=null;
    }
    private void feature(Film f){
        if(page!=GRID||backdrop==null)return;
        if(f!=featured){
            backdrop.setBackground(covers.get(f.key)==null?new Scenery(f.name):null);
            backdrop.animate().cancel();backdrop.setAlpha(.65f);backdrop.animate().alpha(1f).setDuration(170);
        }
        featured=f;
        heroName.setText(f.name);
        heroMeta.setText(metadata(f)+(f.position>0?"    ·    Resume "+Screen.time(f.position):"    ·    OK for details")+
            (f.position>0?"    ·    Menu to remove from Continue watching":"")+
            (f.folder.isEmpty()?"":"    ·    "+f.folder));
        if(covers.get(f.key)!=null)backdrop.setBackground(null);
        backdrop.setImageBitmap(covers.get(f.key));
    }
    private static final int MUSIC=11;
    private android.media.MediaPlayer radio;
    private Hub.Stream audioStream;
    private Dialog browserDialog,musicDialog;
    private final String[] shelfKey={"","","","",""},shelfQuery={"","","","",""};
    private final int[] shelfTop=new int[5];
    private int albumMode;
    private boolean returnToShelf;
    private String audioKey="",musicQuery="",album="";
    private volatile int audioGeneration;
    private int at,offset;
    private boolean openingSong,readySong,repeatSong,likedOnly,startSong;
    private final List<Film> playlist=new ArrayList<>();
    private TextView status;
    private String musicError="";
    private void stopAudio(){
        audioGeneration++;openingSong=readySong=startSong=false;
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
    private float songVolume=1;
    private void updateAudio(){
        if(page!=MUSIC||status==null||musicDesk==null)return;
        musicDesk.refreshPlayer();
        status.removeCallbacks(tickAudio);
        if(readySong&&radio.isPlaying())status.postDelayed(tickAudio,1000);
    }
    private final Runnable tickAudio=this::updateAudio;
    private void musicFail(){
        stopAudio();musicError="Unavailable. Check access, update the hub or try MP3.";updateAudio();
    }
    private void tune(int n){
        if(n<0||n>=playlist.size()||paused)return;
        stopAudio();at=n;openingSong=startSong=true;musicError="";updateAudio();
        int generation=audioGeneration;Hub h=hub;Film track=playlist.get(n);
        tasks.execute(()->{
            try{
                if(generation!=audioGeneration)return;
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
                            openingSong=false;readySong=true;m.setVolume(songVolume,songVolume);m.setLooping(repeatSong);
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
    // While the stream is opening, media keys only change what prepareAsync
    // should do. Opening a second stream here could undo a pending pause.
    private boolean songPlaying(){
        return openingSong?startSong:readySong&&radio.isPlaying();
    }
    private void toggleSong(){setSongPlaying(!songPlaying());}
    private void setSongPlaying(boolean play){
        if(!play){pauseAudio();return;}
        if(paused||playlist.isEmpty())return;
        if(!openingSong&&!readySong){tune(at);return;}
        startSong=true;
        if(readySong&&!radio.isPlaying())radio.start();
        updateAudio();
    }
    private boolean musicKey(KeyEvent e){
        if(playlist.isEmpty()||(page!=MUSIC&&page!=GRID&&page!=DETAIL))return false;
        int key=e.getKeyCode();
        if(key!=KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE&&key!=KeyEvent.KEYCODE_MEDIA_PLAY&&
           key!=KeyEvent.KEYCODE_MEDIA_PAUSE&&key!=KeyEvent.KEYCODE_MEDIA_NEXT&&
           key!=KeyEvent.KEYCODE_MEDIA_PREVIOUS)return false;
        if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0){
            lastInput=SystemClock.elapsedRealtime();
            switch(key){
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:toggleSong();break;
                case KeyEvent.KEYCODE_MEDIA_PLAY:setSongPlaying(true);break;
                case KeyEvent.KEYCODE_MEDIA_PAUSE:setSongPlaying(false);break;
                case KeyEvent.KEYCODE_MEDIA_NEXT:tune(at+1);break;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:tune(at-1);break;
            }
        }
        return true;
    }
    // Header actions replace the view hierarchy synchronously. Restore the actual
    // tab, including a highlighted neighbour, without posting a delayed focus jump.
    private final Map<String,Category> headerTabs=new LinkedHashMap<>();
    private Category activeTab;
    private boolean openingTab;
    private View contentEntry;
    private void focusTab(String name){
        Category tab=headerTabs.get(name);
        if(tab!=null){tab.setFocusableInTouchMode(true);tab.requestFocus();}
    }
    private Category headerTab(String name,int font,boolean active,Runnable open){
        Category tab=new Category(name,font,active,()->{
            int before=revision;
            openingTab=true;
            try{open.run();}finally{openingTab=false;}
            if(revision!=before)focusTab(name);
        });
        headerTabs.put(name,tab);
        if(active)activeTab=tab;
        tab.setOnKeyListener((v,k,e)->{
            if(k!=KeyEvent.KEYCODE_DPAD_DOWN)return false;
            if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0){
                View entry=musicDesk==null?contentEntry:musicDesk.remembered();
                if(entry!=null)entry.requestFocus();
            }
            return true;
        });
        return tab;
    }
    private void bindGridHeader(GridView grid,int count){
        contentEntry=grid;
        grid.setOnKeyListener((v,k,e)->{
            if(k!=KeyEvent.KEYCODE_DPAD_UP||activeTab==null||grid.getSelectedItemPosition()>=count)return false;
            if(e.getAction()==KeyEvent.ACTION_DOWN)activeTab.requestFocus();
            return true;
        });
    }
    private final class Category extends TextView {
        final boolean active;
        final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        Category(String name,int font,boolean active,Runnable open){
            super(Cinema.this);this.active=active;
            setText(name);setTextSize(font);setTypeface(Typeface.DEFAULT_BOLD);
            setMaxLines(1);setGravity(Gravity.CENTER);setFocusable(true);
            if(android.os.Build.VERSION.SDK_INT>=26)setDefaultFocusHighlightEnabled(false);
            setOnClickListener(v->open.run());
            setTextColor(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_focused},{}},new int[]{Color.WHITE,active?MINT:TEXT}));
        }
        protected void onFocusChanged(boolean focused,int direction,android.graphics.Rect old){
            super.onFocusChanged(focused,direction,old);
            if(!focused)setFocusableInTouchMode(false);
            invalidate();
        }
        public void draw(Canvas c){
            int saved=c.save();
            super.draw(c);
            c.restoreToCount(saved);
            if(!isFocused()&&!active)return;
            saved=c.save();
            c.translate(getScrollX(),getScrollY());
            int h=getHeight(),w=getWidth();
            ink.setColor(isFocused()?Color.WHITE:MINT);
            c.drawRoundRect(dp(3),h-dp(isFocused()?5:2),w-dp(3),h,dp(2),dp(2),ink);
            if(isFocused())c.drawCircle(w/2f,dp(4),dp(3),ink);
            c.restoreToCount(saved);
        }
    }
    private TextView libraryHeader(String selectedTab,int existingPadding){
        LinearLayout top=row();
        int width=getResources().getConfiguration().screenWidthDp;
        int margin=Math.max(0,width/32-existingPadding);
        top.setPadding(dp(margin),0,dp(margin),0);
        top.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(page==GRID?headerHeight():(width<960?49:66))));
        int font=width<900?13:width<1100?15:18;
        top.addView(driveMark(),new LinearLayout.LayoutParams(dp(font+10),dp(font+10)));
        top.addView(new View(this),new LinearLayout.LayoutParams(dp(6),1));
        TextView brand=text("Hostia ",font+5,TEXT);brand.setTypeface(Typeface.DEFAULT_BOLD);top.addView(brand);
        top.addView(text("Cinema",font,TEXT),new LinearLayout.LayoutParams(0,-2,1));
        String[] titles={"Home","Movies","Series","Folders","Music","Search","More"};
        Runnable[] open={()->filter(0),()->filter(4),this::series,this::folders,this::music,()->{if(page==MUSIC&&musicDesk!=null)musicDesk.searchSongs();else search();},this::more};
        TextView home=null;
        for(int i=0;i<titles.length;i++){
            if(i==5)top.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
            TextView tab=headerTab(titles[i],font,selectedTab.equals(titles[i]),open[i]);
            if(i==0||selectedTab.equals(titles[i]))home=tab;
            tab.setPadding(dp(font*2/3),0,dp(font*2/3),0);
            top.addView(tab,new LinearLayout.LayoutParams(-2,dp(font+22)));
        }
        return home;
    }
    private MusicDesk musicDesk;
    private void music(){
        layout(MUSIC,"");
        panel.removeAllViews();panel.setPadding(0,0,0,0);
        ((ViewGroup)panel.getParent()).removeView(panel);
        setContentView(panel);
        musicDesk=new MusicDesk();
        musicDesk.build();
    }
    private final class MusicDesk {
        final int surface=0xff121619,base=0xff060d0f,accent=0xff94f4d4;
        final Library.MusicIndex index=library.music;
        final Library.MusicIndex.Place place=index.place(albumMode,album,likedOnly,musicQuery);
        final List<Film> list=new ArrayList<>();
        final Map<String,LinearLayout> entries=new HashMap<>();
        final Map<String,TextView> songTitles=new HashMap<>();

        final String heading=likedOnly?"Liked songs":album.isEmpty()?"All tracks":categoryName(album,albumMode);
        final float unit=Math.min(getResources().getDisplayMetrics().widthPixels/1280f,
                getResources().getDisplayMetrics().heightPixels/690f);
        LinearLayout now;
        View chosenFolder;
        LinearLayout tracks;
        ScrollView songScroll;
        TextView hint,count,refresh,start;
        final Map<String,View[]> actions=new HashMap<>();
        String lastKey="";
        int lastPos,lastColumn;
        boolean savingPlaylist;
        TextView play,elapsed,duration,playerLabel;
        Timeline progress;
        BaseAdapter queueRows;
        Film displayed;
        int cursor=-1;
        String clean(String name){return Library.MusicIndex.clean(name);}
        int px(int n){return Math.round(unit*n);}
        void pad(View v,int x,int y){v.setPadding(px(x),px(y),px(x),px(y));}
        <T extends View> T add(LinearLayout parent,T child,int w,int h,float weight){
            parent.addView(child,new LinearLayout.LayoutParams(w>0?px(w):w,h>0?px(h):h,weight));return child;
        }
        LinearLayout group(LinearLayout parent,boolean vertical,int w,int h,float weight){
            LinearLayout g=new LinearLayout(Cinema.this);
            g.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
            g.setGravity(vertical?Gravity.START:Gravity.CENTER_VERTICAL);
            return parent==null?g:add(parent,g,w,h,weight);
        }
        void gap(LinearLayout parent,int w){add(parent,new View(Cinema.this),w,1,0);}
        TextView label(LinearLayout parent,String name,int size,int color,int width,int height,boolean bold){
            TextView v=text(name,14,color);v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,px(size));
            v.setSingleLine();v.setEllipsize(android.text.TextUtils.TruncateAt.END);
            v.setGravity(Gravity.CENTER_VERTICAL);pad(v,0,0);
            if(bold)v.setTypeface(Typeface.DEFAULT_BOLD);
            return add(parent,v,width,height,width==0?1:0);
        }
        void action(View v,String description,Runnable run){
            v.setId(View.generateViewId());v.setFocusable(true);v.setClickable(true);v.setContentDescription(description);
            v.setOnClickListener(x->run.run());
            if(Build.VERSION.SDK_INT>=26)v.setDefaultFocusHighlightEnabled(false);
            GradientDrawable frame=box(0x2894f4d4);
            frame.setStroke(Math.max(2,px(3)),Color.WHITE);
            StateListDrawable ring=new StateListDrawable();
            ring.addState(new int[]{android.R.attr.state_focused},frame);
            v.setForeground(ring);
        }
        // Focus is a solid button. A saved song or an enabled mode stays dark with a mint glyph.
        TextView command(LinearLayout g,String symbol,String name,int width,Runnable run){
            TextView button=control(g,symbol,name,width,run);
            button.setForeground(null);
            int[] focused={android.R.attr.state_focused},selected={android.R.attr.state_selected},idle={};
            GradientDrawable fill=box(accent);fill.setStroke(Math.max(2,px(2)),Color.WHITE);
            StateListDrawable bg=new StateListDrawable();
            bg.addState(focused,fill);bg.addState(selected,box(0xff1c3934));bg.addState(idle,box(0xff1e292e));
            button.setBackground(bg);
            button.setTextColor(new android.content.res.ColorStateList(new int[][]{focused,selected,idle},new int[]{base,accent,TEXT}));
            button.setOnFocusChangeListener((v,on)->describe(on?v:null));
            return button;
        }
        void describe(View v){
            if(hint==null)return;
            String note="";
            if(v==progress)note=!readySong?"Choose a song first":progress.pending<0?"← →  Seek    ·    OK  Play or pause":"OK  Jump here    ·    Back  Cancel";
            else if(v!=null){
                note=v.getContentDescription().toString();
                if(note.startsWith("Like "))note=v.isSelected()?"Liked    ·    OK  Remove like":"Like song";
                else if(note.startsWith("Play next "))note="Play next";
                else if(note.startsWith("Add to playlist "))note="Add to playlist";
                else if(note.equals("Repeat song"))note=v.isSelected()?"Repeat song on":"Repeat song off";
            }
            if(v==null&&at+1<playlist.size())note="Up next  ·  "+playlist.get(at+1).name;
            if(!note.contentEquals(hint.getText()))hint.setText(note);
        }
        void connectRow(View... row){
            for(int i=1;i<row.length;i++){
                row[i-1].setNextFocusRightId(row[i].getId());
                row[i].setNextFocusLeftId(row[i-1].getId());
            }
        }
        TextView control(LinearLayout g,String symbol,String description,int width,Runnable run){
            TextView v=label(g,symbol,18,TEXT,width,40,true);v.setGravity(Gravity.CENTER);
            action(v,description,run);return v;
        }
        void round(TextView v,int tint){
            GradientDrawable bg=box(tint);bg.setShape(GradientDrawable.OVAL);
            v.setBackground(bg);v.setTextColor(base);
        }
        LinearLayout scroll(LinearLayout parent,int w,int h,float weight){
            ScrollView sc=add(parent,new ScrollView(Cinema.this),w,h,weight);
            sc.setVerticalScrollBarEnabled(false);sc.setFocusable(false);
            LinearLayout contents=group(null,true,0,0,0);
            sc.addView(contents,new ScrollView.LayoutParams(-1,-2));return contents;
        }
        // Only request covers explicitly advertised by the authenticated library.
        // Coalesce album requests and drop recycled tiles before queuing more work.
        final Map<String,Set<Sleeve>> artwork=new LinkedHashMap<>();
        final Set<String> fetching=new HashSet<>(),missing=new HashSet<>();
        void fetchCovers(){
            if(musicDesk!=this||images.isShutdown())return;
            for(Map.Entry<String,Set<Sleeve>> entry:artwork.entrySet()){
                if(fetching.size()>=2)break;
                String key=entry.getKey();
                if(!fetching.add(key))continue;
                Film source=entry.getValue().iterator().next().cover;
                Hub h=hub;String token=h.token,user=username;
                images.execute(()->{
                    Bitmap image=null;
                    try{
                        if(!token.equals(h.token))return;
                        byte[] data=h.fetch("cinema/cover/"+source.source+"/"+source.id,null);
                        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
                        BitmapFactory.decodeByteArray(data,0,data.length,o);
                        if(o.outWidth>0&&o.outHeight>0&&o.outWidth<=4096&&o.outHeight<=4096){
                            o.inJustDecodeBounds=false;o.inSampleSize=1;
                            while(Math.max(o.outWidth,o.outHeight)/o.inSampleSize>480)o.inSampleSize*=2;
                            o.inPreferredConfig=Bitmap.Config.RGB_565;
                            image=BitmapFactory.decodeByteArray(data,0,data.length,o);
                        }
                    }catch(Exception e){
                        if(e instanceof Hub.Rejected&&((Hub.Rejected)e).expired&&!hasSession(h,user,token))return;
                    }
                    Bitmap result=image;
                    runOnUiThread(()->{
                        if(musicDesk!=this||isDestroyed()||h!=hub||!token.equals(h.token))return;
                        fetching.remove(key);
                        Set<Sleeve> targets=artwork.remove(key);
                        if(result==null)missing.add(key);
                        else{
                            covers.put(key,result);
                            if(targets!=null)for(Sleeve tile:targets)if(key.equals(tile.key))tile.picture(result);
                        }
                        fetchCovers();
                    });
                });
            }
        }
        final class Sleeve extends View {
            final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
            final Rect crop=new Rect();
            final RectF bounds=new RectF(0,0,100,100);
            final Path clip=new Path();
            int center;
            LinearGradient tint;
            Film cover;
            String key;
            Bitmap image;
            Sleeve(LinearLayout parent,int size){
                super(Cinema.this);clip.addRoundRect(bounds,5,5,Path.Direction.CW);
                add(parent,this,size,size,0);
            }
            void bind(String seed,Film source){
                cancel();
                cover=source;key=source==null?null:"music/"+source.key;image=null;
                int hue=Math.abs(seed.hashCode()%360);
                int[] colors=new int[5];int[] hues={250,195,20,340,275};
                for(int i=0;i<hues.length;i++)colors[i]=Color.HSVToColor(new float[]{(hues[i]+hue)%360,i==1?.37f:.75f,1});
                tint=new LinearGradient(0,0,100,100,colors,new float[]{0,.34f,.345f,.7f,1},Shader.TileMode.CLAMP);
                center=Color.HSVToColor(new float[]{(hue+25)%360,.55f,1});
                if(isAttachedToWindow())request();
                invalidate();
            }
            void picture(Bitmap bitmap){
                int w=bitmap.getWidth(),h=bitmap.getHeight(),s=Math.min(w,h);
                crop.set((w-s)/2,(h-s)/2,(w-s)/2+s,(h-s)/2+s);
                image=bitmap;invalidate();
            }
            void request(){
                if(key==null||image!=null||missing.contains(key))return;
                Bitmap cached=covers.get(key);
                if(cached!=null){picture(cached);return;}
                artwork.computeIfAbsent(key,ignored->new HashSet<>()).add(this);
                fetchCovers();
            }
            void cancel(){
                Set<Sleeve> waiting=artwork.get(key);
                if(waiting!=null&&waiting.remove(this)&&waiting.isEmpty())artwork.remove(key);
            }
            protected void onAttachedToWindow(){super.onAttachedToWindow();request();}
            protected void onDetachedFromWindow(){cancel();super.onDetachedFromWindow();}
            protected void onDraw(Canvas c){
                int saved=c.save();c.scale(getWidth()/100f,getHeight()/100f);c.clipPath(clip);
                if(image!=null)c.drawBitmap(image,crop,bounds,brush);
                else{
                    brush.setShader(tint);brush.setColor(Color.WHITE);c.drawRect(bounds,brush);brush.setShader(null);
                    brush.setColor(0x70ffffff);brush.setStrokeWidth(.6f);
                    for(int i=0;i<4;i++)c.drawLine(0,50+13*i,40-10*i,100,brush);
                    brush.setColor(0xff17151e);c.drawCircle(60,45,39,brush);
                    brush.setStyle(Paint.Style.STROKE);brush.setColor(0xff453953);
                    for(int r=37;r>10;r-=3)c.drawCircle(60,45,r,brush);
                    brush.setStyle(Paint.Style.FILL);brush.setColor(center);c.drawCircle(60,45,10,brush);
                    brush.setColor(base);c.drawCircle(60,45,1.6f,brush);
                }
                c.restoreToCount(saved);
            }
        }
        void bindSong(Sleeve art,Film song){
            Library.MusicIndex.Group record=index.album(song);
            art.bind(record==null?song.name:record.key,record==null?null:song.cover?song:record.cover);
        }
        TextView track(LinearLayout g,Film t,int size){
            bindSong(new Sleeve(g,size),t);gap(g,10);
            LinearLayout lines=group(g,true,0,-2,1);
            TextView title=label(lines,t.name,16,TEXT,-1,21,true);
            label(lines,details(t),14,MUTED,-1,18,false);
            return title;
        }
        String details(Film song){
            String by=song.artist.isEmpty()?clean(song.folder):song.artist;
            return song.record.isEmpty()||by.equals(song.record)?by:by+"  ·  "+song.record;
        }
        String categoryName(String key,int mode){
            if(mode==4)return library.playlistNames.getOrDefault(key,"Unavailable playlist");
            Library.MusicIndex.Group group=index.group(mode,key);
            return group==null?"Collection unavailable":group.title;
        }
        String subtitle(String key,int mode){
            if(mode==4)return "Playlist";
            Library.MusicIndex.Group group=index.group(mode,key);
            return group==null?"":group.detail;
        }
        List<Film> members(String key,int mode){
            if(mode==4)return library.playlists.getOrDefault(key,Collections.emptyList());
            Library.MusicIndex.Group group=index.group(mode,key);
            return group==null?Collections.emptyList():group.tracks;
        }
        void collectionArt(Sleeve art,String key,int mode){
            if(mode==4){
                List<Film> songs=members(key,mode);
                if(songs.isEmpty())art.bind(key,null);
                else bindSong(art,songs.get(0));
                return;
            }
            Library.MusicIndex.Group group=index.group(mode,key);
            art.bind(key,group==null?null:group.cover);
        }
        final String[] modes={"Folders","Artists","Albums","Genres","Playlists"};
        final class MusicCard {
            final LinearLayout card=group(null,true,0,0,0);
            final Sleeve art;
            final TextView total,name,detail;
            MusicCard(){
                card.setTag(this);card.setLayoutParams(new AbsListView.LayoutParams(-1,px(202)));
                card.setBackground(box(surface));pad(card,12,10);
                LinearLayout top=group(card,false,-1,108,0);
                art=new Sleeve(top,104);gap(top,12);
                total=label(top,"",15,MUTED,0,50,false);
                total.setSingleLine(false);total.setMaxLines(2);
                name=label(card,"",18,TEXT,-1,52,true);
                name.setSingleLine(false);name.setMaxLines(2);
                detail=label(card,"",14,MUTED,-1,21,false);
            }
            View bind(String key,int mode){
                collectionArt(art,key,mode);
                int n=members(key,mode).size();
                total.setText(n+(n==1?" track":" tracks"));
                name.setText(categoryName(key,mode));
                name.setTextColor(key.equals(album)&&mode==albumMode?accent:TEXT);
                detail.setText(subtitle(key,mode));
                return card;
            }
        }
        void browse(int mode){
            if(browserDialog!=null)browserDialog.dismiss();
            Dialog d=new Dialog(Cinema.this,android.R.style.Theme_Material_NoActionBar_Fullscreen);
            browserDialog=d;
            d.setOnDismissListener(x->{if(browserDialog==d)browserDialog=null;});
            showCategory(d,mode,false);
        }
        // Keep one window for the whole library. Selecting a different tab replaces
        // its content without dismissing the dialog or sending focus to a result.
        void showCategory(Dialog d,int mode,boolean keepTab){
            LinearLayout sheet=group(null,true,0,0,0);sheet.setBackgroundColor(base);pad(sheet,40,18);
            LinearLayout head=group(sheet,false,-1,64,0);
            label(head,modes[mode],30,TEXT,0,54,true);
            View[] tabs=new View[modes.length+1];
            for(int i=0;i<modes.length;i++){
                final int choice=i;
                TextView b=command(head,modes[i],modes[i],124,()->{
                    if(choice!=mode)showCategory(d,choice,true);
                });
                tabs[i]=b;
                b.setSelected(i==mode);
                if(i==mode)b.setPaintFlags(b.getPaintFlags()|Paint.UNDERLINE_TEXT_FLAG);
                gap(head,6);
            }
            tabs[modes.length]=command(head,"Close","Close",94,d::dismiss);
            connectRow(tabs);
            tabs[mode].setFocusableInTouchMode(true);
            List<String> keys;
            if(mode==4){
                keys=new ArrayList<>(library.playlists.keySet());
                keys.sort(Comparator.comparing((String k)->categoryName(k,mode),String.CASE_INSENSITIVE_ORDER).thenComparing(Comparator.naturalOrder()));
            }else keys=index.keys(mode);
            LinearLayout tools=group(sheet,false,-1,65,0);
            TextView counter=label(tools,"",16,MUTED,0,40,false);
            label(tools,"Rewind / Fast-forward   ±10",15,MUTED,223,40,false);
            TextView find=command(tools,"Search library","Filter library",250,()->{});
            find.setFocusableInTouchMode(true);
            List<String> visible=new ArrayList<>();
            GradientDrawable ring=box(0x1894f4d4);ring.setStroke(px(4),accent);
            GridView tiles=add(sheet,new GridView(Cinema.this){
                // The platform selector may stay hidden after keyboard input.
                // Paint only the focused grid's selected visible card.
                @Override protected void dispatchDraw(Canvas canvas){
                    super.dispatchDraw(canvas);
                    if(!hasFocus()||getChildCount()==0||visible.isEmpty())return;
                    View selected=getSelectedView();
                    if(selected==null){
                        int anchor=visible.indexOf(shelfKey[mode]);
                        selected=getChildAt(Math.max(0,anchor)-getFirstVisiblePosition());
                    }
                    if(selected!=null){
                        ring.setBounds(selected.getLeft(),selected.getTop(),selected.getRight(),selected.getBottom());
                        ring.draw(canvas);
                    }
                }
                @Override public void onWindowFocusChanged(boolean inFront){
                    super.onWindowFocusChanged(inFront);
                    // A tap on the on-screen keyboard leaves Android in touch
                    // mode. Restore the selection before the next remote key.
                    if(inFront&&hasFocus()&&isInTouchMode())requestFocusFromTouch();
                }
            },-1,0,1);
            tiles.setNumColumns(5);tiles.setHorizontalSpacing(px(12));tiles.setVerticalSpacing(px(12));
            tiles.setSelector(new ColorDrawable(Color.TRANSPARENT));
            tiles.setOnFocusChangeListener((v,on)->v.invalidate());
            tiles.setVerticalScrollBarEnabled(true);
            BaseAdapter adapter=new BaseAdapter(){
                public int getCount(){return visible.size();}
                public String getItem(int i){return visible.get(i);}
                public long getItemId(int i){return i;}
                public View getView(int i,View recycled,ViewGroup parent){
                    MusicCard card=recycled==null?new MusicCard():(MusicCard)recycled.getTag();
                    return card.bind(getItem(i),mode);
                }
            };
            tiles.setAdapter(adapter);
            tiles.setFocusableInTouchMode(true);
            java.util.function.Consumer<Boolean> reload=stayOnTab->{
                visible.clear();
                String[] terms=Library.MusicIndex.terms(shelfQuery[mode]);
                for(String key:keys)if(terms.length==0||Library.MusicIndex.contains(
                        mode==4?Library.MusicIndex.fold(categoryName(key,mode)):index.group(mode,key).search,terms))visible.add(key);
                find.setText(terms.length==0?"Search library":shelfQuery[mode]);
                counter.setText(mode==4&&keys.isEmpty()?"Choose + next to a song to create a playlist.":visible.isEmpty()?"No matches. Clear the search or choose another category.":visible.size()==1?"1 result":visible.size()+" results");
                int anchor=visible.indexOf(shelfKey[mode]),top=shelfTop[mode];
                adapter.notifyDataSetChanged();
                if(stayOnTab)tabs[mode].requestFocus();
                else if(visible.isEmpty())find.requestFocus();
                else tiles.requestFocusFromTouch();
                if(!visible.isEmpty())tiles.setSelectionFromTop(Math.max(0,anchor),anchor<0?0:top);
            };
            tiles.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onNothingSelected(AdapterView<?> a){}
                public void onItemSelected(AdapterView<?> a,View v,int i,long id){
                    if(i<0||i>=visible.size())return;
                    String key=visible.get(i);shelfKey[mode]=key;shelfTop[mode]=v==null?0:v.getTop();
                    String title=categoryName(key,mode);
                    counter.setText(mode==0?key.replaceFirst("^Music/",""):mode==2?title+"  ·  "+subtitle(key,mode):title);
                }
            });
            tiles.setOnItemClickListener((a,v,i,id)->{
                String key=visible.get(i);shelfKey[mode]=key;shelfTop[mode]=v==null?0:v.getTop();
                if(!key.equals(album)||albumMode!=mode||!musicQuery.isEmpty())offset=0;
                albumMode=mode;album=key;likedOnly=false;musicQuery="";returnToShelf=true;
                d.dismiss();music();
            });
            find.setOnClickListener(v->{
                if(browserDialog!=d||!d.isShowing()||paused||musicDialog!=null&&musicDialog.isShowing())return;
                EditText input=new EditText(Cinema.this);input.setSingleLine();input.setHint("Name or path");
                input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(128)});
                input.setText(shelfQuery[mode]);input.selectAll();
                input.addTextChangedListener(new android.text.TextWatcher(){
                    public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                    public void onTextChanged(CharSequence s,int start,int before,int count){lastInput=SystemClock.elapsedRealtime();}
                    public void afterTextChanged(android.text.Editable s){}
                });
                musicDialog=musicPrompt().setTitle("Search "+modes[mode]).setView(input)
                    .setPositiveButton("Search",(x,y)->{shelfQuery[mode]=input.getText().toString().trim();reload.accept(false);})
                    .setNeutralButton("Clear",(x,y)->{shelfQuery[mode]="";reload.accept(false);})
                    .setNegativeButton("Cancel",null).show();
                input.requestFocus();
            });
            d.setOnKeyListener((dialog,key,event)->{
                if(musicKey(event))return true;
                if(event.getAction()==KeyEvent.ACTION_DOWN){
                    // Dialog keys bypass Activity.onUserInteraction.
                    lastInput=SystemClock.elapsedRealtime();
                    // A held arrow can scroll the grid, but must stop at the
                    // first control it reaches instead of bouncing to search.
                    if(event.getRepeatCount()>0&&(head.hasFocus()||find.hasFocus())&&
                       (key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN))return true;
                    if(head.hasFocus()){
                        if(key==KeyEvent.KEYCODE_DPAD_UP){find.requestFocus();return true;}
                        if(key==KeyEvent.KEYCODE_DPAD_DOWN){
                            (visible.isEmpty()?find:tiles).requestFocus();return true;
                        }
                        if((key==KeyEvent.KEYCODE_DPAD_LEFT&&tabs[0].hasFocus())||
                           (key==KeyEvent.KEYCODE_DPAD_RIGHT&&tabs[modes.length].hasFocus()))return true;
                    }else if(tiles.hasFocus()){
                        int pos=tiles.getSelectedItemPosition();
                        if(key==KeyEvent.KEYCODE_DPAD_UP&&pos<tiles.getNumColumns()){
                            tabs[mode].requestFocus();return true;
                        }
                        if(key==KeyEvent.KEYCODE_DPAD_RIGHT&&(visible.size()==1||pos==visible.size()-1)){
                            find.requestFocus();return true;
                        }
                    }else if(find.hasFocus()){
                        if(key==KeyEvent.KEYCODE_DPAD_UP){tabs[mode].requestFocus();return true;}
                        if(key==KeyEvent.KEYCODE_DPAD_DOWN||key==KeyEvent.KEYCODE_DPAD_LEFT){
                            (visible.isEmpty()?tabs[mode]:tiles).requestFocus();return true;
                        }
                    }
                }
                if(key==KeyEvent.KEYCODE_MENU){
                    // Keep both halves of the remote press in the shelf window.
                    // The editor must get focus after Menu has been released.
                    if(event.getAction()==KeyEvent.ACTION_UP&&!event.isCanceled())find.post(find::performClick);
                    return true;
                }
                if(key==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD||key==KeyEvent.KEYCODE_MEDIA_REWIND){
                    if(event.getAction()==KeyEvent.ACTION_DOWN&&!visible.isEmpty()){
                        int delta=key==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD?10:-10;
                        int pos=Math.max(0,tiles.getSelectedItemPosition());
                        tiles.requestFocus();tiles.setSelection(Math.max(0,Math.min(visible.size()-1,pos+delta)));
                    }
                    return true;
                }
                return false;
            });
            d.setContentView(sheet);
            if(!d.isShowing())d.show();
            reload.accept(keepTab);
        }

        void collection(LinearLayout bin,String title,String path,boolean liked){
            boolean selected=liked==likedOnly&&path.equals(album);
            TextView v=label(bin,title,16,selected?accent:TEXT,-1,44,true);pad(v,10,0);
            if(selected){chosenFolder=v;v.setBackground(box(0xff1c2827));}
            action(v,title,()->{offset=0;returnToShelf=false;album=path;likedOnly=liked;musicQuery="";music();});
        }
        void choose(int pos,boolean shuffle){
            if(list.isEmpty())return;
            playlist.clear();playlist.addAll(list);if(shuffle)Collections.shuffle(playlist);
            cursor=-1;tune(pos);
        }
        AlertDialog.Builder musicPrompt(){
            return new AlertDialog.Builder(Cinema.this).setOnKeyListener((d,key,event)->musicKey(event));
        }
        void searchSongs(){
            EditText q=new EditText(Cinema.this);q.setSingleLine();q.setHint("Song, artist, album, genre or folder");
            q.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(128)});
            q.setText(musicQuery);q.selectAll();
            musicDialog=musicPrompt().setTitle("Search music").setView(q)
                .setPositiveButton("Search",(d,p)->{musicQuery=q.getText().toString().trim();music();})
                .setNeutralButton("Clear",(d,p)->{musicQuery="";music();})
                .setNegativeButton("Cancel",null).show();
            q.requestFocus();
        }
        void notifyMusic(String text){
            if(musicDesk==this)Toast.makeText(Cinema.this,text,Toast.LENGTH_SHORT).show();
        }
        void pickPlaylist(Film t){
            if(savingPlaylist){notifyMusic("Saving playlist…");return;}
            List<String> keys=new ArrayList<>(library.playlists.keySet());
            keys.sort(Comparator.comparing(k->library.playlistNames.get(k),String.CASE_INSENSITIVE_ORDER));
            String[] names=new String[keys.size()+1];
            names[0]="+  New playlist";
            for(int i=0;i<keys.size();i++){
                String key=keys.get(i);
                names[i+1]=(library.playlists.get(key).contains(t)?"✓  ":"")+library.playlistNames.get(key);
            }
            musicDialog=musicPrompt().setTitle("Add to playlist")
                .setItems(names,(dialog,n)->{
                    if(n>0){
                        String key=keys.get(n-1);
                        savePlaylist(t,key,library.playlistNames.get(key));return;
                    }
                    EditText input=new EditText(Cinema.this);
                    input.setSingleLine();input.setHint("Playlist name");
                    input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(64)});
                    musicDialog=musicPrompt().setTitle("New playlist").setView(input)
                        .setPositiveButton("Create",(d,p)->{
                            String name=input.getText().toString().trim();
                            if(name.isEmpty())notifyMusic("Enter a playlist name.");
                            else savePlaylist(t,null,name);
                        }).setNegativeButton("Cancel",null).show();
                }).setNegativeButton("Cancel",null).show();
        }
        void savePlaylist(Film t,String key,String name){
            Hub h=hub;Library shown=library;String user=username,token=h.token;
            savingPlaylist=true;
            tasks.execute(()->{
                try{
                    JSONObject edit=new JSONObject().put("action",key==null?"create":"update").put("name",name);
                    JSONArray ids=new JSONArray();
                    if(key!=null){
                        // Append to the latest unfiltered revision. Never reconstruct a playlist from visible rows.
                        JSONArray all=new JSONArray(h.api("cinema/playlists",null));
                        JSONObject target=null;
                        for(int i=0;i<all.length();i++)if(key.equals(all.getJSONObject(i).getString("id")))target=all.getJSONObject(i);
                        if(target==null||target.getInt("missing")!=0||!name.equals(target.getString("name"))){
                            runOnUiThread(()->notifyMusic("Playlist changed or songs unavailable. Refresh Music."));return;
                        }
                        ids=target.getJSONArray("tracks");
                        for(int i=0;i<ids.length();i++)if(ids.getLong(i)==t.id){
                            runOnUiThread(()->notifyMusic("Already in "+name));return;
                        }
                        if(ids.length()>=500){runOnUiThread(()->notifyMusic("This playlist is full."));return;}
                        edit.put("id",target.getLong("id")).put("revision",target.getLong("revision"));
                    }
                    if(!h.api("cinema/playlists",edit.put("tracks",ids.put(t.id))).isEmpty()){
                        runOnUiThread(()->notifyMusic("Update the hub to save playlists."));return;
                    }
                    JSONArray updated=new JSONArray(h.api("cinema/playlists",null));
                    Map<Long,Film> songs=new HashMap<>();
                    for(Film song:shown.songs)songs.put(song.id,song);
                    Map<String,String> titles=new HashMap<>();
                    Map<String,List<Film>> lists=new HashMap<>();
                    for(int i=0;i<updated.length();i++){
                        JSONObject item=updated.getJSONObject(i);
                        String id=item.getString("id");
                        titles.put(id,item.getString("name"));
                        JSONArray tracks=item.getJSONArray("tracks");
                        List<Film> order=new ArrayList<>();
                        for(int j=0;j<tracks.length();j++){
                            Film song=songs.get(tracks.getLong(j));
                            if(song!=null)order.add(song);
                        }
                        lists.put(id,order);
                    }
                    runOnUiThread(()->{
                        if(library!=shown||hub!=h)return;
                        shown.playlistNames.clear();shown.playlistNames.putAll(titles);
                        shown.playlists.clear();shown.playlists.putAll(lists);
                        notifyMusic("Added to "+name);
                    });
                }catch(Exception e){
                    if(e instanceof Hub.Rejected&&((Hub.Rejected)e).expired&&!hasSession(h,user,token))return;
                    runOnUiThread(()->notifyMusic("Could not confirm the playlist. Refresh Music and check it."));
                }finally{runOnUiThread(()->savingPlaylist=false);}
            });
        }
        void song(int pos){
            Film t=list.get(pos);
            LinearLayout r=group(tracks,false,-1,56,0);
            LinearLayout entry=group(r,false,0,54,1);
            entries.put(t.key,entry);
            action(entry,t.name,()->{
                if(!playlist.isEmpty()&&playlist.get(at).key.equals(t.key))toggleSong();else choose(pos,false);
            });
            label(entry,""+(pos+1),14,MUTED,40,45,false).setGravity(Gravity.CENTER);
            songTitles.put(t.key,track(entry,t,40));
            gap(r,5);
            TextView next=command(r,"≡+","Play next "+t.name,44,()->{
                if(playlist.isEmpty()){choose(pos,false);return;}
                if(playlist.get(at).key.equals(t.key)){notifyMusic("Already playing");return;}
                for(int i=playlist.size()-1;i>at;i--)if(playlist.get(i).key.equals(t.key))playlist.remove(i);
                playlist.add(at+1,t);cursor=-1;updateAudio();notifyMusic("Playing next · "+t.name);
            });
            gap(r,5);
            TextView plus=command(r,"+","Add to playlist "+t.name,44,()->pickPlaylist(t));
            gap(r,5);
            TextView star=command(r,t.saved?"♥":"♡","Like "+t.name,44,()->{});
            star.setSelected(t.saved);
            star.setOnClickListener(v->{
                // Disabling a focused view makes Android jump to the first focusable tab.
                if(star.getTag()!=null)return;
                Hub h=hub;String user=username,token=h.token;
                boolean save=!t.saved;
                star.setTag(Boolean.TRUE);star.setText("…");
                tasks.execute(()->{
                    try{
                        h.api("cinema/watchlist",t.json().put("saved",save));
                        runOnUiThread(()->{
                            if(hub!=h)return;
                            t.saved=save;
                            if(musicDesk!=null)musicDesk.showLike(t);
                        });
                    }catch(Exception e){
                        if(e instanceof Hub.Rejected&&((Hub.Rejected)e).expired&&!hasSession(h,user,token))return;
                        runOnUiThread(()->{if(musicDesk!=null){musicDesk.showLike(t);musicDesk.notifyMusic("Could not save favorite.");}});
                    }
                });
            });
            View[] row={entry,next,plus,star};
            actions.put(t.key,row);connectRow(row);
            if(chosenFolder!=null)entry.setNextFocusLeftId(chosenFolder.getId());
            star.setNextFocusRightId(progress.getId());
            View[] above=pos==offset?null:actions.get(list.get(pos-1).key);
            for(int i=0;i<row.length;i++){
                int column=i;
                row[i].setOnFocusChangeListener((v,on)->{
                    if(on){place.index=lastPos=pos;place.key=lastKey=t.key;place.column=lastColumn=column;}
                    describe(on&&column>0?v:null);
                });
                if((pos==offset&&offset>0)||(pos==offset+Library.MusicIndex.ROWS-1&&pos+1<list.size())){
                    int direction=pos==offset?-1:1;
                    row[i].setOnKeyListener((v,key,event)->{
                        if(key!=(direction>0?KeyEvent.KEYCODE_DPAD_DOWN:KeyEvent.KEYCODE_DPAD_UP))return false;
                        if(event.getAction()==KeyEvent.ACTION_DOWN){
                            int y=songScroll.getScrollY()+direction*r.getHeight();
                            renderSongs("",pos+direction,column,y,true);updateAudio();
                        }
                        return true;
                    });
                }
                if(above!=null){
                    row[i].setNextFocusUpId(above[i].getId());
                    above[i].setNextFocusDownId(row[i].getId());
                }
            }
        }
        void showLike(Film t){
            if(!list.contains(t))return;
            View[] row=actions.get(t.key);
            if(row!=null){
                TextView star=(TextView)row[3];
                star.setTag(null);star.setSelected(t.saved);star.setText(t.saved?"♥":"♡");
                if(star.hasFocus())describe(star);
            }
            if(likedOnly&&!t.saved){
                boolean focused=tracks.hasFocus();
                int scroll=songScroll.getScrollY();
                list.remove(t);
                renderSongs(lastKey,lastPos,lastColumn,scroll,focused);
                updateAudio();
            }
        }
        View remembered(){
            View[] row=actions.get(lastKey);
            return row==null?start:row[lastColumn];
        }
        void renderSongs(String key,int pos,int column,int y,boolean focus){
            tracks.removeAllViews();actions.clear();entries.clear();songTitles.clear();cursor=-1;
            songScroll.scrollTo(0,0);
            String notice=libraryStatus(library);
            count.setText(list.size()+(list.size()==1?" track":" tracks")+(notice.isEmpty()?"":"   ·   "+notice));
            if(list.isEmpty()){
                TextView empty=label(tracks,!notice.isEmpty()?libraryHelp():library.songs.isEmpty()?"Add songs to Music inside your linked Cinema folder, then refresh.":"No matches. Select All tracks to reset.",16,MUTED,-1,70,false);
                empty.setSingleLine(false);
                offset=0;lastKey="";
            }else{
                int target=Library.MusicIndex.locate(list,key,pos);
                lastPos=target;lastKey=list.get(target).key;lastColumn=column;
                offset=Library.MusicIndex.window(target,list.size(),place.first);
                for(int i=offset;i<Math.min(offset+Library.MusicIndex.ROWS,list.size());i++)song(i);
            }
            int scroll=Math.max(0,y+px(56)*(place.first-offset));
            place.first=offset;
            View target=remembered();
            if(focus){target.setFocusableInTouchMode(true);target.requestFocus();}
            if(scroll>0||lastPos>offset)songScroll.post(()->{
                if(musicDesk==this&&remembered()==target){
                    if(scroll>0)songScroll.scrollTo(0,scroll);
                    if(!actions.isEmpty())target.requestRectangleOnScreen(new Rect(0,0,target.getWidth(),target.getHeight()),true);
                }
            });
        }
        void refreshMusic(){
            Hub h=hub;
            Runnable restore=()->{
                music();
                MusicDesk desk=musicDesk;
                desk.refresh.setFocusableInTouchMode(true);desk.refresh.requestFocus();
            };
            run("Finding songs…",()->new Library(h),l->{
                replaceLibrary(l);
                restore.run();
            },restore);
        }
        void build(){
            List<Film> source=album.isEmpty()?library.songs:members(album,albumMode);
            String[] terms=Library.MusicIndex.terms(musicQuery);
            for(Film t:source)if((!likedOnly||t.saved)&&index.matches(t,terms))list.add(t);
            panel.setBackgroundColor(base);
            libraryHeader("Music",0);
            message=text("",14,0xffffb779);message.setVisibility(View.GONE);panel.addView(message);
            LinearLayout body=group(panel,false,-1,0,1);pad(body,40,0);body.setGravity(Gravity.TOP);
            LinearLayout bin=scroll(body,230,-2,0);bin.setBackground(box(surface));pad(bin,14,12);
            label(bin,"▥  Library",22,TEXT,-1,40,true);
            collection(bin,"◉   All tracks","",false);collection(bin,"♡   Liked songs","",true);
            label(bin,"B R O W S E",12,MUTED,-1,36,true);
            for(int i=0;i<modes.length;i++){
                final int mode=i;
                TextView v=label(bin,modes[i],17,TEXT,-1,48,true);pad(v,10,0);
                action(v,modes[i],()->browse(mode));
                if(!album.isEmpty()&&i==albumMode){chosenFolder=v;v.setTextColor(accent);v.setBackground(box(0xff1c2827));}
            }
            gap(body,10);
            LinearLayout center=group(body,true,0,-1,1);center.setBackground(box(surface));
            LinearLayout hero=group(center,false,-1,184,0);pad(hero,23,18);
            GradientDrawable sky=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff483eb0,0xff245999,0xff12395a});
            sky.setCornerRadius(px(12));hero.setBackground(sky);
            Sleeve heroArt=new Sleeve(hero,144);
            if(album.isEmpty())heroArt.bind(heading,null);else collectionArt(heroArt,album,albumMode);
            gap(hero,24);
            LinearLayout copy=group(hero,true,0,-2,1);
            String context=album.isEmpty()?"H O S T I A    /    M U S I C":subtitle(album,albumMode);
            label(copy,context,album.isEmpty()?12:16,TEXT,-1,24,true);
            TextView title=label(copy,heading,heading.length()>26?24:heading.length()>16?30:50,TEXT,-1,68,true);
            if(heading.length()>26){title.setSingleLine(false);title.setMaxLines(2);}
            count=label(copy,"",15,TEXT,-1,25,false);
            LinearLayout tools=group(center,false,-1,66,0);pad(tools,20,0);
            tools.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xff1e3155,surface}));
            start=control(tools,"▶","Play collection",40,()->choose(0,false));round(start,accent);
            control(tools,"⇄","Shuffle",55,()->choose(0,true));
            add(tools,new View(Cinema.this),0,1,1);
            TextView search=control(tools,musicQuery.isEmpty()?"Search songs or folders":musicQuery,"Search music",332,this::searchSongs);
            search.setBackground(box(0xff233043));search.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,px(15));
            search.setTextColor(MUTED);search.setGravity(Gravity.CENTER_VERTICAL);pad(search,16,0);
            refresh=control(tools,"↻","Refresh",50,this::refreshMusic);
            refresh.setOnKeyListener((v,k,e)->{
                if(k!=KeyEvent.KEYCODE_DPAD_DOWN||actions.isEmpty())return false;
                if(e.getAction()==KeyEvent.ACTION_DOWN)remembered().requestFocus();
                return true;
            });
            tracks=scroll(center,-1,0,1);pad(tracks,9,0);
            songScroll=(ScrollView)tracks.getParent();
            gap(body,10);
            LinearLayout side=group(body,true,348,-1,0);side.setBackground(box(surface));pad(side,18,8);
            playerLabel=label(side,"Now playing",19,TEXT,-1,44,true);
            now=group(side,true,-1,-2,0);now.setGravity(Gravity.CENTER_HORIZONTAL);
            playerControls(side);
            songScroll.setOnScrollChangeListener((v,x,y,oldX,oldY)->place.y=y);
            renderSongs(place.key,place.index,place.column,place.y,!openingTab);
            if(chosenFolder!=null)chosenFolder.setOnKeyListener((v,k,e)->{
                if(k!=KeyEvent.KEYCODE_DPAD_RIGHT||actions.isEmpty())return false;
                if(e.getAction()==KeyEvent.ACTION_DOWN)remembered().requestFocus();
                return true;
            });
            updateAudio();
        }
        void playerControls(LinearLayout mid){
            LinearLayout bar=group(mid,false,-1,40,0);
            elapsed=label(bar,"0:00",14,MUTED,54,32,false);
            progress=add(bar,new Timeline(),0,36,1);
            duration=label(bar,"0:00",14,MUTED,54,32,false);duration.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            LinearLayout keys=group(mid,false,-1,50,0);keys.setGravity(Gravity.CENTER);
            TextView previous=command(keys,"|◀","Previous",52,()->tune(at-1));gap(keys,6);
            play=command(keys,"▶","Play",52,()->{if(playlist.isEmpty())choose(0,false);else toggleSong();});gap(keys,6);
            TextView next=command(keys,"▶|","Next",52,()->tune(at+1));gap(keys,6);
            TextView repeat=command(keys,repeatSong?"↺1":"↺","Repeat song",52,()->{});gap(keys,6);
            repeat.setSelected(repeatSong);
            repeat.setOnClickListener(v->{
                repeatSong=!repeatSong;if(readySong)radio.setLooping(repeatSong);
                repeat.setSelected(repeatSong);repeat.setText(repeatSong?"↺1":"↺");
                if(v.hasFocus())describe(v);
            });
            TextView stop=command(keys,"□","Stop",52,()->{stopAudio();playlist.clear();at=0;musicError="";updateAudio();});
            LinearLayout levels=group(mid,false,-1,48,0);levels.setGravity(Gravity.CENTER);
            TextView lower=command(levels,"−","Volume down",52,()->changeVolume(-.1f));
            status=label(levels,"100%",15,TEXT,64,42,false);status.setGravity(Gravity.CENTER);
            TextView louder=command(levels,"+","Volume up",52,()->changeVolume(.1f));gap(levels,6);
            TextView queue=command(levels,"Queue","Queue",110,this::showQueue);
            hint=label(mid,"",16,accent,-1,32,true);hint.setGravity(Gravity.CENTER);
            View[] keysRow={previous,play,next,repeat,stop},below={lower,lower,louder,queue,queue};
            connectRow(keysRow);connectRow(lower,louder,queue);
            for(int i=0;i<keysRow.length;i++){
                keysRow[i].setNextFocusUpId(progress.getId());
                keysRow[i].setNextFocusDownId(below[i].getId());
            }
            lower.setNextFocusUpId(previous.getId());louder.setNextFocusUpId(next.getId());queue.setNextFocusUpId(repeat.getId());
            View.OnKeyListener backToList=(v,k,e)->{
                if(k!=KeyEvent.KEYCODE_DPAD_LEFT)return false;
                if(e.getAction()==KeyEvent.ACTION_DOWN)remembered().requestFocus();
                return true;
            };
            previous.setOnKeyListener(backToList);lower.setOnKeyListener(backToList);
        }
        final class QueueRow {
            final LinearLayout line=group(null,false,0,0,0);
            final Sleeve art;
            final TextView name,artist,number;
            QueueRow(){
                line.setTag(this);
                line.setLayoutParams(new AbsListView.LayoutParams(-1,px(70)));
                pad(line,12,7);
                number=label(line,"",16,MUTED,58,44,true);
                art=new Sleeve(line,48);gap(line,14);
                LinearLayout copy=group(line,true,0,-2,1);
                name=label(copy,"",18,TEXT,-1,26,true);
                artist=label(copy,"",15,MUTED,-1,22,false);
            }
            View bind(Film song,int pos){
                bindSong(art,song);
                name.setText(song.name);name.setTextColor(pos==at?accent:TEXT);
                artist.setText(details(song));
                number.setText(pos==at?"▶":Integer.toString(pos+1));
                number.setTextColor(pos==at?accent:MUTED);
                return line;
            }
        }
        void showQueue(){
            if(playlist.isEmpty()){Toast.makeText(Cinema.this,"Choose a track first",Toast.LENGTH_SHORT).show();return;}
            queueRows=new BaseAdapter(){
                public int getCount(){return playlist.size();}
                public Film getItem(int i){return playlist.get(i);}
                public long getItemId(int i){return i;}
                public View getView(int i,View recycled,ViewGroup parent){
                    QueueRow row=recycled==null?new QueueRow():(QueueRow)recycled.getTag();
                    return row.bind(getItem(i),i);
                }
            };
            AlertDialog dialog=musicPrompt().setTitle("Play queue")
                .setAdapter(queueRows,(d,n)->tune(n))
                .setNegativeButton("Close",null).show();
            musicDialog=dialog;
            ListView rows=dialog.getListView();
            rows.setDrawSelectorOnTop(true);
            GradientDrawable ring=box(0x2894f4d4);ring.setStroke(Math.max(2,px(3)),Color.WHITE);
            rows.setSelector(ring);rows.setSelectionFromTop(at,px(72));rows.requestFocus();
            dialog.setOnDismissListener(d->{queueRows=null;if(musicDialog==dialog)musicDialog=null;});
        }
        void changeVolume(float delta){
            songVolume=Math.max(0,Math.min(1,songVolume+delta));
            if(readySong)radio.setVolume(songVolume,songVolume);
            status.setText(Math.round(songVolume*100)+"%");
        }
        final class Timeline extends View {
            final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
            int length,position,pending=-1;
            Film track;
            Timeline(){
                super(Cinema.this);
                setId(View.generateViewId());
                if(Build.VERSION.SDK_INT>=26)setDefaultFocusHighlightEnabled(false);
                setFocusableInTouchMode(true);setClickable(true);setContentDescription("Seek in song");
                setOnClickListener(v->{
                    if(!readySong)return;
                    if(pending<0){toggleSong();return;}
                    position=pending;pending=-1;radio.seekTo(position);
                    sync(track,position,length);
                    status.postDelayed(tickAudio,250);
                });
            }
            void sync(Film next,int pos,int total){
                if(track!=next||!readySong)pending=-1;
                track=next;position=pos;length=total;
                String clock=time(pending<0?position:pending);
                if(!clock.contentEquals(elapsed.getText()))elapsed.setText(clock);
                elapsed.setTextColor(pending>=0?0xffffce82:isFocused()?TEXT:MUTED);
                if(isFocused())describe(this);
                invalidate();
            }
            protected void onFocusChanged(boolean on,int direction,Rect old){
                super.onFocusChanged(on,direction,old);
                if(!on){pending=-1;describe(null);}
                sync(track,position,length);
            }
            public boolean onKeyDown(int key,KeyEvent e){
                if(key==KeyEvent.KEYCODE_DPAD_RIGHT||key==KeyEvent.KEYCODE_DPAD_LEFT){
                    if(readySong&&length>0){
                        int step=e.getRepeatCount()<5?5000:e.getRepeatCount()<14?10000:20000;
                        pending=Math.max(0,Math.min(length-1,(pending<0?position:pending)+(key==KeyEvent.KEYCODE_DPAD_RIGHT?step:-step)));
                        sync(track,position,length);
                    }
                    return true;
                }
                if(key==KeyEvent.KEYCODE_DPAD_DOWN){play.requestFocus();return true;}
                return super.onKeyDown(key,e);
            }
            protected void onDraw(Canvas c){
                boolean focus=isFocused();
                float y=getHeight()/2f,edge=px(focus?15:9),end=getWidth()-edge,half=px(focus?4:2);
                float x=edge+(end-edge)*(pending<0?position:pending)/Math.max(1f,length);
                if(focus){
                    ink.setColor(Color.WHITE);c.drawRoundRect(0,0,getWidth(),getHeight(),y,y,ink);
                    int p=px(2);ink.setColor(accent);c.drawRoundRect(p,p,getWidth()-p,getHeight()-p,y,y,ink);
                }
                ink.setColor(focus?0xff57b69b:0xff374349);c.drawRoundRect(edge,y-half,end,y+half,half,half,ink);
                ink.setColor(focus?base:accent);c.drawRoundRect(edge,y-half,x,y+half,half,half,ink);
                c.drawCircle(x,y,px(focus?10:5),ink);
                if(focus){ink.setColor(pending>=0?0xffffce82:Color.WHITE);c.drawCircle(x,y,px(6),ink);}
            }
        }
        String time(int ms){return String.format(Locale.ROOT,"%d:%02d",ms/60000,ms/1000%60);}
        void refreshPlayer(){
            Film t=playlist.isEmpty()?null:playlist.get(at);
            boolean playing=songPlaying();
            String banner=openingSong?(playing?"Loading…":"Paused · Loading…"):readySong&&!playing?"Paused":"Now playing";
            if(!banner.contentEquals(playerLabel.getText()))playerLabel.setText(banner);
            String symbol=playing?"Ⅱ":"▶";
            if(!symbol.contentEquals(play.getText())){
                play.setText(symbol);play.setContentDescription(playing?"Pause":"Play");
                if(play.hasFocus())describe(play);
            }
            int length=readySong?Math.max(0,radio.getDuration()):0,pos=readySong?radio.getCurrentPosition():0;
            String total=time(length);
            if(!total.contentEquals(duration.getText()))duration.setText(total);
            progress.sync(t,pos,length);
            if(cursor<0)status.setText(Math.round(songVolume*100)+"%");
            if(!musicError.isEmpty())warn(musicError);
            if(cursor==at&&displayed==t)return;
            displayed=t;cursor=at;
            if(queueRows!=null)queueRows.notifyDataSetChanged();
            if(tracks.hasFocus()&&entries.containsKey(lastKey)&&entries.get(lastKey).hasFocus())describe(null);
            if(musicError.isEmpty())message.setVisibility(View.GONE);
            now.removeAllViews();
            Sleeve art=new Sleeve(now,284);
            if(t==null)art.bind("Hostia",null);else bindSong(art,t);
            label(now,t==null?"Choose a song":t.name,21,TEXT,-1,40,true);
            label(now,t==null?"Your queue starts here":details(t),15,MUTED,-1,20,false);

            for(Map.Entry<String,LinearLayout> pair:entries.entrySet()){
                boolean on=t!=null&&pair.getKey().equals(t.key);
                LinearLayout row=pair.getValue();
                row.setBackground(box(on?0xff1c2827:surface));
                songTitles.get(pair.getKey()).setTextColor(on?accent:TEXT);
            }
        }
    }

private Showcase lounge;
    private String shelfName="",homeKey="";
    private boolean motion(){return flag("motion");}
    private int columnsFor(int width){
        int base=width>=900?5:width>=760?4:3;
        return choice("density")==1?Math.max(3,base-1):choice("density")==2?base+1:base;
    }
    private String installedVersion(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(Exception missing){return "unknown";}
    }
    private void diagnostics(){
        Hub source=hub;
        long start=SystemClock.elapsedRealtime();
        run("Checking the current connection…",()->{
            JSONObject status=source.get("status");
            if(!"hostia-hub".equals(status.optString("service")))throw new Hub.Rejected("Unexpected service. Verify the hub again.");
            if(status.optJSONObject("profile")==null)throw new Hub.Rejected("Sign in to this hub again.");
            return SystemClock.elapsedRealtime()-start;
        },elapsed->{
            reachability(true);
            layout(DETAIL,"Connection check");
            line("Hostia TV "+installedVersion()+"    ·    Android API "+Build.VERSION.SDK_INT,16,MINT);
            line((source.tunnel?"Temporary link":source.origin.endsWith(":47832")?"Home network":"Direct Internet")
                +"    ·    Hub response in "+elapsed+" ms",17,TEXT);
            line(library.all.size()+" videos    ·    "+library.songs.size()+" songs    ·    "+covers.size()/1024+" KiB of cached artwork",16,MUTED);
            line("Press Up during a video for buffer and transfer details.",15,MUTED);
            LinearLayout r=row();
            button(r,"Done",this::more).requestFocus();
            button(r,"Check again",this::diagnostics);
            button(r,"Help",this::help);
        },this::more);
    }
    private void preferences(){
        layout(DETAIL,"Cinema preferences");
        line("Video grid",15,MINT);
        LinearLayout sizes=row();
        String[] names={"Standard","Larger covers","More titles"};
        for(int i=0;i<names.length;i++){
            int n=i;
            TextView b=button(sizes,names[i],()->{setChoice("density",n);grid();});
            if(choice("density")==n)b.requestFocus();
        }
        line("Sort videos",15,MINT);
        LinearLayout sorts=row();
        String[] labels={"Library order","Title A–Z","Title Z–A","Largest first"};
        for(int i=0;i<labels.length;i++){
            int n=i;
            button(sorts,(choice("sort")==i?"✓  ":"")+labels[i],()->{setChoice("sort",n);grid();});
        }
        line("Series stay in episode order. Home remembers your selected title.",14,MUTED);
        LinearLayout theme=row();
        button(theme,flag("aurora")?"Background  ·  Aurora":"Background  ·  Cinema",()->{setFlag("aurora",!flag("aurora"));grid();});
        button(theme,flag("relatedOff")?"Suggestions  ·  Off":"Suggestions  ·  On",()->{setFlag("relatedOff",!flag("relatedOff"));grid();});
        button(theme,"Done",this::more);
        line("Suggestions use your saved and partly watched folders on this hub.",14,MUTED);
    }
    private List<Film> orderedVideos(){
        int sort=choice("sort");
        if(sort==0)return library.all;
        ArrayList<Film> titles=new ArrayList<>(library.all);
        Comparator<Film> byName=(a,b)->Library.MusicIndex.compareNames(a.name,b.name);
        titles.sort(sort==1?byName:sort==2?byName.reversed():Comparator.comparingLong((Film f)->f.size).reversed().thenComparing(byName));
        return titles;
    }
    private TextView heading(String name,int size){
        TextView t=text(name,size,TEXT);t.setTypeface(Typeface.DEFAULT_BOLD);return t;
    }
    private LinearLayout stack(LinearLayout parent){
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        parent.addView(body,new LinearLayout.LayoutParams(0,-2,1));return body;
    }
    private LinearLayout strip(LinearLayout parent){
        LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);parent.addView(r);return r;
    }
    private void surface(LinearLayout body){
        GradientDrawable bg=box(0xff101c1e);bg.setStroke(dp(1),0xff293c40);
        body.setBackground(bg);body.setPadding(dp(16),dp(9),dp(16),dp(9));
    }
    private void gap(LinearLayout parent,int size){
        parent.addView(new View(this),new LinearLayout.LayoutParams(dp(size),dp(size)));
    }
    private LinearLayout castPanel(){
        LinearLayout r=row();surface(r);
        LinearLayout body=stack(r);
        TextView title=heading("  Hostia Cast",20);
        CastArt icon=new CastArt(this,true);
        LinearLayout name=strip(body);name.addView(icon,dp(22),dp(22));name.addView(title);
        r.addView(new CastArt(this,false),new LinearLayout.LayoutParams(0,dp(104),0.53f));
        return body;
    }
    private final class PlaybackSwitch extends TextView {
        final String key,label;
        PlaybackSwitch(String key,String label){
            super(Cinema.this);this.key=key;this.label=label;
            setTextSize(15);setGravity(Gravity.CENTER_VERTICAL);setPadding(dp(9),0,dp(9),0);
            setFocusable(true);setOnFocusChangeListener((v,on)->render());
            setOnClickListener(v->{setFlag(key,!enabledFlag());render();});render();
        }
        boolean enabledFlag(){return key.equals("auto")?auto():motion();}
        void render(){
            boolean on=enabledFlag();
            setText(label+" · "+(on?"On":"Off"));
            setTextColor(isFocused()?MINT:TEXT);
            GradientDrawable bg=box(isFocused()?0xff193c36:Color.TRANSPARENT);
            if(isFocused())bg.setStroke(dp(2),MINT);
            setBackground(bg);
            GradientDrawable track=box(on?MINT:0xff496064);track.setSize(dp(36),dp(18));
            GradientDrawable knob=box(on?BG:TEXT);knob.setShape(GradientDrawable.OVAL);
            LayerDrawable toggle=new LayerDrawable(new Drawable[]{track,knob});
            toggle.setLayerInset(1,dp(on?20:2),dp(2),dp(on?2:20),dp(2));
            setCompoundDrawablesWithIntrinsicBounds(null,null,toggle,null);
        }
        public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info){
            super.onInitializeAccessibilityNodeInfo(info);info.setClassName("android.widget.Switch");
            info.setCheckable(true);info.setChecked(enabledFlag());
        }
    }
    private PlaybackSwitch playback(LinearLayout body){
        surface(body);body.addView(heading("Playback",17));
        PlaybackSwitch autoplay=new PlaybackSwitch("auto","Autoplay next video");
        body.addView(autoplay,-1,dp(36));
        body.addView(new PlaybackSwitch("motion","Motion previews"),-1,dp(36));
        body.addView(text("Muted previews use extra data.",13,MUTED));
        return autoplay;
    }
    // The shortcuts sit on the right, but Cast is on the left. Geometric
    // focus search alone jumps over the entire Cast section on a D-pad.
    private static int focusId(View v){
        if(v.getId()==View.NO_ID)v.setId(View.generateViewId());
        return v.getId();
    }
    private void more(){
        secondaryPage("More");
        LinearLayout r=row();
        r.addView(heading("More options",19),new LinearLayout.LayoutParams(0,-2,1));
        contentEntry=button(r,"All videos",()->filter(4));
        if(!openingTab)contentEntry.requestFocus();
        button(r,"Continue watching",()->filter(1));
        button(r,"Watchlist",()->filter(2));
        button(r,"Refresh",this::refresh);
        LinearLayout shortcuts=r;
        if(!libraryStatus(library).isEmpty())line(libraryHelp(),15,TEXT);
        gap(panel,6);
        LinearLayout castBox=castPanel();
        castBox.addView(text(hub.tunnel?"Connect on home Wi-Fi to use Cast.":"Share a browser tab or window from your PC.",15,MUTED));
        LinearLayout actions=strip(castBox);
        if(!hub.tunnel){
            TextView start=button(actions,"Cast",this::cast);
            start.setTypeface(Typeface.DEFAULT_BOLD);
            start.setOnFocusChangeListener((v,on)->{
                GradientDrawable bg=box(on?0xff193c36:MINT);
                if(on)bg.setStroke(dp(2),MINT);
                start.setBackground(bg);start.setTextColor(on?MINT:BG);
                start.setScaleX(on?1.1f:1);start.setScaleY(on?1.1f:1);
            });
            start.setBackground(box(MINT));start.setTextColor(BG);
        }
        if(!library.all.isEmpty())button(actions,"Watch party",()->{
            Film choice=library.all.get(0);
            for(Film f:library.all)if(f.key.equals(homeKey)){choice=f;break;}
            selectPartyFilm(choice);
        });
        gap(panel,12);r=row();r.setGravity(Gravity.TOP);
        PlaybackSwitch first=playback(stack(r));gap(r,12);
        View entry=actions.getChildCount()>0?actions.getChildAt(0):first;
        for(int i=1;i<shortcuts.getChildCount();i++){
            View shortcut=shortcuts.getChildAt(i);
            shortcut.setNextFocusDownId(focusId(entry));
            shortcut.setNextFocusUpId(focusId(activeTab));
        }
        for(int i=0;i<actions.getChildCount();i++){
            View action=actions.getChildAt(i);
            action.setNextFocusUpId(focusId(contentEntry));
            action.setNextFocusDownId(focusId(first));
        }
        first.setNextFocusUpId(focusId(entry==first?contentEntry:entry));
        LinearLayout device=stack(r);surface(device);
        device.addView(heading("This TV",17));
        LinearLayout tools=strip(device);
        button(tools,"Cinema preferences",this::preferences);
        updates.attach(button(tools,"Updates",()->updates.click()),true);
        tools=strip(device);
        button(tools,"Connection check",this::diagnostics);
        button(tools,"Help",this::help);
        r=row();
        r.addView(text("Hostia TV "+installedVersion()+"   ·   "+username,14,MUTED),new LinearLayout.LayoutParams(0,-2,1));
        if(!hub.tunnel)button(r,"Switch profile",this::profiles);
        button(r,"Sign out",this::logout);
        button(r,"Back to Home",()->filter(0));
    }
    private void chooseFilm(Film f,boolean now){
        selected=f;retain=f.key;resetQueue();
        if(now)play(f.position);else details();
    }
    private final class Showcase {
        final FrameLayout root=new FrameLayout(Cinema.this);
        final ImageView art=new ImageView(Cinema.this);
        final LinearLayout body=new LinearLayout(Cinema.this);
        final Map<String,List<Film>> sections=new LinkedHashMap<>();
        final ArrayList<Film> visible=new ArrayList<>();
        final ArrayList<ImageView> pictures=new ArrayList<>();
        final ArrayList<FilmRow> rows=new ArrayList<>();
        final ScrollView feed=new ScrollView(Cinema.this){
            // Reveal a whole row (including its heading) instead of snapping to the focused child.
            protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect){return 0;}
        };
        final LinkedHashSet<String> requested=new LinkedHashSet<>();
        final boolean detail;
        final int columns;
        final int id=revision;
        final int wide=getResources().getConfiguration().screenWidthDp;
        final int tall=getResources().getConfiguration().screenHeightDp;
        final int margin=Math.max(16,wide/32);
        final int small=tall<480?12:15;
        final LinearLayout strip=new LinearLayout(Cinema.this);
        final TextView title=text("",Math.min(54,tall/11),TEXT),group=text("",small,MINT),meta=text("",small+2,TEXT);

        Film current;
        TextView playButton,clearButton;
        int firstLoaded=-1,lastLoaded=-1;
        final Runnable motionStart=()->{if(lounge==this&&!paused&&current!=null&&motion()){if(scanningPoster)browser.postDelayed(this::motionWhenReady,500);else animateFilm(current);}};
        final Runnable fetchArt=this::nextImage;
        LinearLayout lineView(){
            LinearLayout row=new LinearLayout(Cinema.this);row.setGravity(Gravity.CENTER_VERTICAL);body.addView(row,new LinearLayout.LayoutParams(-1,-2));return row;
        }
        void space(){body.addView(new View(Cinema.this),new LinearLayout.LayoutParams(1,0,1));}
        void spacer(LinearLayout r){r.addView(new View(Cinema.this),new LinearLayout.LayoutParams(0,1,1));}
        TextView nav(LinearLayout row,String label,Runnable click){
            return nav(row,label,click,false);
        }
        TextView nav(LinearLayout row,String label,Runnable click,boolean activeTab){
            TextView t=detail?new Category(label,wide<960?13:17,activeTab,click)
                :headerTab(label,wide<960?13:17,activeTab,click);
            t.setPadding(dp(wide<960?7:12),0,dp(wide<960?7:12),0);
            row.addView(t,new LinearLayout.LayoutParams(-2,dp(wide<960?37:43)));
            return t;
        }
        void shade(GradientDrawable.Orientation o,int... colors){
            View layer=new View(Cinema.this);layer.setBackground(new GradientDrawable(o,colors));root.addView(layer,new FrameLayout.LayoutParams(-1,tallPx(72)));
        }
        int tallPx(int percent){return dp(tall*percent/100);}
        void add(String name,List<Film> items){if(!items.isEmpty())sections.put(name,items);}
        Showcase(boolean details){
            detail=details;columns=details?4:columnsFor(wide);
            if(flag("aurora"))root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff07161c,0xff153536,0xff262342}));
            else root.setBackgroundColor(0xff050d0e);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setBackground(new GradientDrawable(GradientDrawable.Orientation.BL_TR,new int[]{0xff072526,0xff214442,0xff283548}));
            root.addView(art,new FrameLayout.LayoutParams(-1,tallPx(72)));
            shade(GradientDrawable.Orientation.LEFT_RIGHT,0xfa050d0e,0xcc050d0e,0x44050d0e,0x00050d0e);
            shade(GradientDrawable.Orientation.TOP_BOTTOM,0xa0050d0e,0x00050d0e,0x00050d0e,0x38050d0e,0xff050d0e);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(margin),dp(6),dp(margin),dp(12));root.addView(body);
            LinearLayout top=lineView();
            if(details){
                nav(top,"←   Back",Cinema.this::grid);spacer(top);
                nav(top,"Playback settings",Cinema.this::settings);
                nav(top,"Watch party",Cinema.this::partyLobby);
            }else{
                top.addView(driveMark(),new LinearLayout.LayoutParams(dp(28),dp(28)));
                TextView word=text("  Hostia",wide<900?17:22,TEXT);word.setTypeface(Typeface.DEFAULT_BOLD);top.addView(word);
                top.addView(text(" Cinema",wide<900?17:22,TEXT));spacer(top);
                nav(top,"Home",()->filter(0),true);
                nav(top,"Movies",()->filter(4));
                nav(top,"Series",Cinema.this::series);
                nav(top,"Folders",Cinema.this::folders);
                nav(top,"Music",Cinema.this::music);spacer(top);
                nav(top,"Search",Cinema.this::search);nav(top,"More",Cinema.this::more);
                TextView avatar=button(top,username.substring(0,1).toUpperCase(Locale.ROOT),Cinema.this::more);
                avatar.setPadding(0,0,0,0);avatar.setLayoutParams(new LinearLayout.LayoutParams(dp(34),dp(34)));
                avatar.setBackground(box(0xff26655e));avatar.setClipToOutline(true);
            }
            message=text("",small,0xffffd69a);message.setVisibility(View.GONE);body.addView(message);
            if(details)space();
            group.setLetterSpacing(.23f);group.setSingleLine(true);group.setTypeface(Typeface.DEFAULT_BOLD);
            title.setTypeface(Typeface.DEFAULT_BOLD);title.setLetterSpacing(-.035f);title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);title.setPadding(0,0,0,0);
            meta.setSingleLine(true);
            for(TextView v:new TextView[]{group,title,meta})body.addView(v,new LinearLayout.LayoutParams(dp(wide*7/10),-2));
            if(details&&!selected.note.isEmpty()){
                TextView note=text(selected.note,small,TEXT);note.setMaxLines(2);note.setEllipsize(android.text.TextUtils.TruncateAt.END);
                body.addView(note,new LinearLayout.LayoutParams(dp(wide/2),-2));
            }
            LinearLayout actions=lineView();
            playButton=button(actions,"▶  Play",()->chooseFilm(current,true));
            playButton.setTypeface(Typeface.DEFAULT_BOLD);playButton.setTextSize(small+2);
            playButton.setPadding(dp(21),dp(10),dp(21),dp(10));
            if(details){
                Film f=selected;
                if(f.position>0){
                    button(actions,"Remove from Continue watching",()->confirmRemoval(f));
                    button(actions,"Restart",()->play(0));
                }
                LinearLayout extras=lineView();
                button(extras,f.saved?"★  Saved":"＋  Watchlist",()->{
                    Hub h=hub;
                    run("Updating watchlist…",()->h.api("cinema/watchlist",f.json().put("saved",!f.saved)),v->{f.saved=!f.saved;details();},Cinema.this::details);
                });
                if(queue.step(f,-1)!=null)button(extras,"Previous",()->jump(-1));
                if(queue.step(f,1)!=null)button(extras,"Next",()->jump(1));
            }else{
                contentEntry=playButton;
                button(actions,"Details",()->chooseFilm(current,false));
                clearButton=button(actions,"Remove from Continue watching",()->confirmRemoval(current));
                clearButton.setVisibility(View.GONE);
            }
            if(details)space();
            strip.setOrientation(LinearLayout.VERTICAL);
            if(!details){
                group.setVisibility(View.GONE);title.setTextSize(Math.min(36,tall/19));
                meta.setTextSize(small);meta.setPadding(0,0,0,0);
                for(int i=0;i<actions.getChildCount();i++)actions.getChildAt(i).setPadding(dp(16),dp(6),dp(16),dp(6));
            }
            feed.setVerticalScrollBarEnabled(false);feed.setFocusable(false);
            feed.setOverScrollMode(View.OVER_SCROLL_NEVER);
            feed.addView(strip,new ScrollView.LayoutParams(-1,-2));
            body.addView(feed,details?new LinearLayout.LayoutParams(-1,tallPx(38)):new LinearLayout.LayoutParams(-1,0,1));
            List<Film> watching=new ArrayList<>(),saved=new ArrayList<>(),related=new ArrayList<>(),episodes=new ArrayList<>();
            for(Film f:library.all){
                if(f.position>0)watching.add(f);
                if(f.saved)saved.add(f);
                if(episode(f))episodes.add(f);
                if(details&&selected!=f&&selected.folder.equals(f.folder)&&selected.source.equals(f.source))related.add(f);
            }
            if(details){
                if(episode(selected)){
                    List<Film> row=seasons().get(season(selected));
                    if(row!=null){row.remove(selected);add(season(selected),row);}
                }
                add("In this folder",related);
                if(related.isEmpty()&&library.all.size()>1){
                    List<Film> rest=new ArrayList<>(library.all);rest.remove(selected);add("More to watch",rest);
                }
            }else{
                add("Continue watching",watching);
                List<Film> videos=orderedVideos();
                if(!temporary()){
                    Map<String,Film> byKey=new HashMap<>();
                    for(Film f:videos)byKey.put(f.key,f);
                    ArrayList<Film> recent=new ArrayList<>();
                    for(String k:prefs.getString("recentVideos","").split(",")){
                        Film f=byKey.get(k);
                        if(f!=null&&recent.size()<columns)recent.add(f);
                    }
                    add("New on this TV",recent);
                }
                add("All videos",videos);add("Watchlist",saved);add("Series",episodes);
                if(!flag("relatedOff")){
                    Set<String> favourites=new HashSet<>();
                    for(Film f:videos)if(!f.folder.isEmpty()&&(f.saved||f.position>0))favourites.add(f.folder);
                    for(Film f:videos)if(favourites.contains(f.folder)&&!f.saved&&f.position==0&&related.size()<columns)related.add(f);
                    add("From your favourite folders",related);
                }
            }
        }
        void start(){
            lounge=this;setContentView(root);
            if(!sections.isEmpty()){
                String name=!detail&&sections.containsKey(shelfName)?shelfName:sections.keySet().iterator().next();
                int pos=0;
                if(!detail)for(int i=0;i<sections.get(name).size();i++)if(sections.get(name).get(i).key.equals(homeKey))pos=i;
                int initial=0;
                for(Map.Entry<String,List<Film>> section:sections.entrySet()){
                    List<Film> titles=section.getValue();
                    if(section.getKey().equals(name))initial=rows.size()+pos/columns;
                    for(int n=0;n<titles.size();n+=columns){
                        FilmRow row=new FilmRow(section.getKey(),titles,n,rows.size());
                        rows.add(row);
                    }
                }
                loadAround(initial);
                if(!detail)select(sections.get(name).get(pos));
                if(!detail)for(int i=0;i<((ViewGroup)playButton.getParent()).getChildCount();i++){
                    ((ViewGroup)playButton.getParent()).getChildAt(i).setOnKeyListener((v,k,e)->{
                        if(k==KeyEvent.KEYCODE_DPAD_UP&&!detail){
                            if(e.getAction()==KeyEvent.ACTION_DOWN)activeTab.requestFocus();
                            return true;
                        }
                        if(k!=KeyEvent.KEYCODE_DPAD_DOWN)return false;
                        if(e.getAction()==KeyEvent.ACTION_DOWN)rows.get(activeRow).focus(activeColumn);
                        return true;
                    });
                }
                activeRow=initial;activeColumn=pos%columns;
                feed.post(()->{if(lounge==this)reveal(rows.get(activeRow),false);});
                browser.postDelayed(fetchArt,180);
            }else feed.setVisibility(View.GONE);
            if(detail)select(selected);
            // Giving Play touch focus first would consume the next pointer tap.
            if(openingTab)return;
            if(!detail&&returnToTile&&!rows.isEmpty())rows.get(activeRow).focus(activeColumn);
            else{
                playButton.setFocusableInTouchMode(true);
                playButton.requestFocus();
            }
        }
        void select(Film f){
            if(!detail)homeKey=f.key;
            if(current!=f){
                endTrailer();current=f;
                art.animate().cancel();art.setAlpha(.55f);art.animate().alpha(1).setDuration(230);
                browser.removeCallbacks(motionStart);browser.postDelayed(motionStart,1600);
            }
            title.setText(f.name);
            group.setText((f.folder.isEmpty()?"Linked folder":f.folder).toUpperCase(Locale.ROOT));
            playButton.setText(f.position>0?"▶   Resume":"▶   Play");
            if(clearButton!=null)clearButton.setVisibility(f.position>0?View.VISIBLE:View.GONE);
            meta.setText(metadata(f)+(f.position>0&&f.duration>0?"    ·    "+Screen.time(Math.max(0,f.duration-f.position))+" left":"")+
                (!detail&&f.position>0?"    ·    Menu to remove":""));
            art.setBackground(covers.get(f.key)==null?new Scenery(f.name):null);
            art.setImageBitmap(covers.get(f.key));
            browser.removeCallbacks(fetchArt);browser.postDelayed(fetchArt,170);
        }
        int activeRow,activeColumn;
        final class FilmRow {
            final String section;
            final List<Film> titles;
            final int offset,index;
            final LinearLayout line=new LinearLayout(Cinema.this);
            final ArrayList<ImageView> posters=new ArrayList<>();
            final TextView heading;
            FilmRow(String section,List<Film> titles,int offset,int index){
                this.section=section;this.titles=titles;this.offset=offset;this.index=index;
                if(offset==0){
                    heading=text(section,detail?small+5:small+2,TEXT);heading.setPadding(dp(4),0,0,0);heading.setTypeface(Typeface.DEFAULT_BOLD);
                    heading.setSingleLine();heading.setGravity(Gravity.CENTER_VERTICAL);
                    strip.addView(heading,new LinearLayout.LayoutParams(-1,dp(small+(detail?22:13))));
                }else heading=null;
                strip.addView(line,new LinearLayout.LayoutParams(-1,tallPx(detail?29:19)));
            }
            void focus(int column){
                mount();
                View tile=line.getChildAt(Math.min(column,line.getChildCount()-1));
                if(tile!=null){tile.setFocusableInTouchMode(true);tile.requestFocus();}
            }
            void mount(){
                if(line.getChildCount()>0)return;
                for(int i=offset;i<Math.min(offset+columns,titles.size());i++)addTile(i);
            }
            void addTile(int i){
                Film f=titles.get(i);
                LinearLayout tile=new LinearLayout(Cinema.this);tile.setOrientation(LinearLayout.VERTICAL);
                tile.setPadding(dp(5),dp(3),dp(5),0);tile.setFocusable(true);tile.setClickable(true);
                tile.setOnClickListener(v->chooseFilm(f,false));
                FrameLayout image=new FrameLayout(Cinema.this);
                image.setBackground(box(PANEL));image.setClipToOutline(true);
                ImageView pic=new ImageView(Cinema.this);pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
                if(covers.get(f.key)==null)pic.setBackground(new Scenery(f.name));pic.setImageBitmap(covers.get(f.key));
                image.addView(pic,new FrameLayout.LayoutParams(-1,-1));posters.add(pic);
                if(f.position>0&&f.duration>0){
                    ProgressBar bar=new ProgressBar(Cinema.this,null,android.R.attr.progressBarStyleHorizontal);
                    bar.setProgressTintList(android.content.res.ColorStateList.valueOf(MINT));bar.setMax(f.duration);bar.setProgress(f.position);
                    FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,dp(7),Gravity.BOTTOM);lp.setMargins(dp(9),0,dp(9),dp(6));image.addView(bar,lp);
                }
                tile.addView(image,new LinearLayout.LayoutParams(-1,0,1));
                TextView name=text((f.saved?"★  ":"")+f.name,small,TEXT);name.setSingleLine();name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setPadding(0,dp(2),0,dp(3));tile.addView(name,new LinearLayout.LayoutParams(-1,-2));
                tile.setOnFocusChangeListener((v,on)->{
                    GradientDrawable border=box(Color.TRANSPARENT);border.setStroke(dp(3),MINT);
                    image.setForeground(on?border:null);name.setTextColor(on?MINT:TEXT);
                    if(on){
                        activeRow=index;activeColumn=i%columns;
                        if(!detail){returnToTile=true;shelfName=section;select(f);}
                        loadAround(index);reveal(this,true);
                    }
                });
                tile.setOnKeyListener((v,k,e)->{
                    if(k!=KeyEvent.KEYCODE_DPAD_LEFT&&k!=KeyEvent.KEYCODE_DPAD_RIGHT&&
                       k!=KeyEvent.KEYCODE_DPAD_UP&&k!=KeyEvent.KEYCODE_DPAD_DOWN)return false;
                    if(e.getAction()!=KeyEvent.ACTION_DOWN)return true;
                    if(k==KeyEvent.KEYCODE_DPAD_LEFT||k==KeyEvent.KEYCODE_DPAD_RIGHT){
                        int column=i%columns+(k==KeyEvent.KEYCODE_DPAD_LEFT?-1:1);
                        if(column>=0&&column<line.getChildCount())focus(column);
                    }else{
                        int dest=index+(k==KeyEvent.KEYCODE_DPAD_UP?-1:1);
                        if(dest<0){if(!detail)returnToTile=false;playButton.requestFocus();}
                        else if(dest<rows.size())rows.get(dest).focus(i%columns);
                    }
                    return true;
                });
                line.addView(tile,new LinearLayout.LayoutParams(dp((wide-2*margin)/columns),-1));
            }
        }
        void reveal(FilmRow row,boolean animate){
            int top=(row.heading==null?row.line:row.heading).getTop();
            int bottom=row.line.getBottom(),height=feed.getHeight();
            if(height==0)return;
            int dest=feed.getScrollY();
            if(top<dest)dest=top;
            else if(bottom>dest+height)dest=bottom-height;
            if(!animate)feed.scrollTo(0,dest);
            else feed.smoothScrollTo(0,dest);
        }
        void loadAround(int center){
            // Keep row heights stable, but only allocate artwork and controls close to the viewport.
            int low=Math.max(0,center-3),high=Math.min(rows.size()-1,center+3);
            if(firstLoaded==low&&lastLoaded==high)return;
            for(int i=firstLoaded;i>=0&&i<=lastLoaded;i++)if(i<low||i>high){
                FilmRow old=rows.get(i);old.line.removeAllViews();old.posters.clear();
            }
            firstLoaded=low;lastLoaded=high;
            visible.clear();pictures.clear();
            HashSet<String> nearby=new HashSet<>();
            for(int i=low;i<=high;i++){
                FilmRow row=rows.get(i);row.mount();
                for(int j=0;j<row.posters.size();j++){
                    Film title=row.titles.get(row.offset+j);
                    nearby.add(title.key);visible.add(title);pictures.add(row.posters.get(j));
                }
            }
            // Retry evicted covers when returning to the row.
            requested.retainAll(nearby);
            browser.removeCallbacks(fetchArt);browser.postDelayed(fetchArt,170);
        }
        void repaint(Film f){
            if(lounge!=this)return;
            for(int i=0;i<visible.size();i++)if(visible.get(i)==f){pictures.get(i).setBackground(null);pictures.get(i).setImageBitmap(covers.get(f.key));}
            if(current==f)select(f);
        }
        void nextImage(){
            if(lounge!=this||paused||scanningPoster)return;
            List<Film> work=new ArrayList<>();if(current!=null)work.add(current);work.addAll(visible);
            for(Film f:work){
                if(covers.get(f.key)!=null||!requested.add(f.key))continue;
                if(f.cover){
                    Hub source=hub;images.execute(()->{
                        if(revision!=id)return;
                        Bitmap decoded=null;
                        try{
                            byte[] b=source.fetch("cinema/cover/"+f.source+"/"+f.id,null);
                            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(b,0,b.length,o);
                            if(o.outWidth>0&&o.outWidth<=4096&&o.outHeight>0&&o.outHeight<=4096){
                                o.inJustDecodeBounds=false;o.inSampleSize=1;while(o.outWidth/o.inSampleSize>640||o.outHeight/o.inSampleSize>480)o.inSampleSize*=2;
                                o.inPreferredConfig=Bitmap.Config.RGB_565;decoded=BitmapFactory.decodeByteArray(b,0,b.length,o);
                            }
                        }catch(Exception ignored){}
                        Bitmap result=decoded;
                        runOnUiThread(()->{if(lounge==this&&result!=null){covers.put(f.key,result);repaint(f);}});
                    });
                }else{scanningPoster=true;still(f,id,null);return;}
            }
        }
        void motionWhenReady(){if(lounge==this){browser.removeCallbacks(motionStart);motionStart.run();}}
        android.media.MediaPlayer trailer;
        TextureView surface;
        String trailerKey;
        Hub.Stream trailerStream;
        final Runnable timeout=this::endTrailer;
        void endTrailer(){
            browser.removeCallbacks(timeout);
            if(trailer==null)return;
            android.media.MediaPlayer previous=trailer;trailer=null;
            root.removeView(surface);surface=null;
            trailerStream.close();
            previous.release();
            String k=trailerKey;Hub h=hub;
            if(!tasks.isShutdown())tasks.execute(()->stopPreview(h,k));
            posterDone(id);
        }
        void animateFilm(Film f){
            if(trailer!=null||f.format.matches("AVI|WMV|FLV|MPG|MPEG"))return;
            Hub h=hub;scanningPoster=true;
            tasks.execute(()->{
                try{
                    String k=openKey(h,f);
                    runOnUiThread(()->{
                        if(lounge!=this||paused||current!=f||!motion()){
                            if(!tasks.isShutdown())tasks.execute(()->stopPreview(h,k));posterDone(id);return;
                        }
                        trailerStream=h.new Stream(k,f.size,true);
                        trailerKey=k;
                        android.media.MediaPlayer m=trailer=new android.media.MediaPlayer();
                        TextureView texture=surface=new TextureView(Cinema.this);
                        texture.setAlpha(0);
                        texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener(){
                            public void onSurfaceTextureAvailable(SurfaceTexture st,int w,int ht){
                                if(trailer!=m)return;
                                Surface target=new Surface(st);
                                try{
                                    m.setSurface(target);m.setVolume(0,0);
                                    m.setOnErrorListener((x,i,j)->{if(trailer==x)endTrailer();return true;});
                                    m.setOnCompletionListener(x->{if(trailer==x)endTrailer();});
                                    m.setOnPreparedListener(x->{
                                        if(trailer!=x)return;
                                        int vw=x.getVideoWidth(),vh=x.getVideoHeight();
                                        if(vw<=0||vh<=0){endTrailer();return;}
                                        float scale=Math.max((float)w/vw,(float)ht/vh);
                                        Matrix matrix=new Matrix();matrix.setScale(vw*scale/w,vh*scale/ht,w/2f,ht/2f);
                                        texture.setTransform(matrix);
                                        x.setVolume(0,0);x.start();
                                        texture.animate().alpha(1).setDuration(280);
                                    });
                                    m.setDataSource(trailerStream);m.prepareAsync();
                                }catch(Exception failed){endTrailer();}finally{target.release();}
                            }
                            public boolean onSurfaceTextureDestroyed(SurfaceTexture st){return true;}
                            public void onSurfaceTextureUpdated(SurfaceTexture st){}
                            public void onSurfaceTextureSizeChanged(SurfaceTexture st,int w,int ht){}
                        });
                        browser.postDelayed(timeout,10500);
                        root.addView(texture,1,new FrameLayout.LayoutParams(-1,tallPx(72)));
                    });
                }catch(Exception ignored){posterDone(id);}
            });
        }
    }
    private final java.util.regex.Pattern showPattern=java.util.regex.Pattern.compile("(?i)\\b(?:S(\\d{1,3})\\s*E|Episode\\s*|Ep\\s*)(\\d{1,5})\\b");
    private String season(Film f){
        java.util.regex.Matcher m=showPattern.matcher(f.name);
        if(!m.find())return "";
        String prefix=f.name.substring(0,m.start()).replaceFirst("[- ]+$","");
        if(prefix.isEmpty())prefix=f.folder.isEmpty()?"Series":f.folder;
        return prefix+"   ·   Season "+(m.group(1)==null?1:Integer.parseInt(m.group(1)));
    }
    private int number(Film f){
        java.util.regex.Matcher m=showPattern.matcher(f.name);
        return m.find()?Integer.parseInt(m.group(2)):0;
    }
    private Map<String,List<Film>> seasons(){
        Map<String,List<Film>> groups=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(Film f:library.all){
            String key=season(f);
            if(!key.isEmpty())groups.computeIfAbsent(key,x->new ArrayList<>()).add(f);
        }
        for(List<Film> row:groups.values())row.sort(Comparator.comparingInt(this::number));
        return groups;
    }
    private String seriesFilter="";
    private void series(){
        Map<String,Integer> counts=new LinkedHashMap<>();
        for(Map.Entry<String,List<Film>> entry:seasons().entrySet())counts.put(entry.getKey(),entry.getValue().size());
        collections(counts,true);
    }
    private boolean episode(Film f){return f.name.matches("(?i).*\\b(S\\d+\\s*E\\d+|Episode\\s*\\d+|Ep\\s*\\d+)\\b.*");}

    private void grid(){
        layout(GRID,"");cards=null;schedulePoll();
        if(filter==0&&query.isEmpty()&&!library.all.isEmpty()){new Showcase(false).start();return;}
        panel.removeAllViews();panel.setPadding(dp(28),0,dp(28),dp(12));
        TextView all=libraryHeader(!query.isEmpty()?"Search":new String[]{"Home","More","More","Folders","Movies","Series"}[filter],28);
        panel.addView(message);
        ArrayList<Film> list=new ArrayList<>();
        String[] terms=Library.MusicIndex.terms(query);
        for(Film f:orderedVideos()){
            if(filter==5&&(!episode(f)||!seriesFilter.isEmpty()&&!seriesFilter.equalsIgnoreCase(season(f))))continue;
            if(filter==3&&!folder.equals(f.folder.isEmpty()?"Linked folder":f.folder))continue;
            if((filter==1&&f.position<=0)||(filter==2&&!f.saved))continue;
            if(terms.length==0||Library.MusicIndex.contains(Library.MusicIndex.fold(f.name+" "+f.folder+" "+f.note+" "+f.format),terms))list.add(f);
        }
        if(filter==5)list.sort(Comparator.comparing(this::season,String.CASE_INSENSITIVE_ORDER).thenComparingInt(this::number));
        String section=query.isEmpty()?new String[]{"All videos","Continue watching","Watchlist",folder,"All videos",seriesFilter.isEmpty()?"Series":seriesFilter}[filter]:"Results for "+query;
        if(!list.isEmpty())spotlight(section+"   ·   "+list.size());
        else line(section,16,MUTED);
        if(list.isEmpty()){
            line(library.all.isEmpty()&&!libraryStatus(library).isEmpty()?libraryHelp():library.all.isEmpty()?"No videos yet. Ask the owner to share videos with this account.":"Nothing here yet. Choose All videos to browse.",18,TEXT);
            all.requestFocus();return;
        }
        if(!retain.isEmpty()){
            for(int i=0;i<list.size();i++)if(retain.equals(list.get(i).key))index=i;
            retain="";
        }
        int width=getResources().getConfiguration().screenWidthDp;
        int columns=columnsFor(width);
        int tileHeight=Math.max(78,Math.min((browseHeight()-headerHeight()-stripHeight()-36)/3,(width-56-10*(columns-1))*10/(16*columns)));
        GridView g=new GridView(this);cards=g;g.setNumColumns(columns);bindGridHeader(g,columns);
        g.setVerticalSpacing(dp(8));g.setHorizontalSpacing(dp(10));g.setPadding(0,dp(8),0,0);
        g.setVerticalScrollBarEnabled(false);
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
                frame.setLayoutParams(new AbsListView.LayoutParams(-1,dp(tileHeight)));
                frame.setBackground(box(PANEL));frame.setClipToOutline(true);
                Bitmap cover=covers.get(film.key);
                ImageView art=new ImageView(Cinema.this);if(cover==null)art.setBackground(new Scenery(film.name));
                art.setImageBitmap(cover);art.setScaleType(ImageView.ScaleType.CENTER_CROP);frame.addView(art);
                if(cover==null&&film.cover&&loading.add(film.key)){
                    Hub source=hub;
                    int generation=viewerGeneration;String token=source.token;
                    images.execute(()->{
                        if(generation!=viewerGeneration||!token.equals(source.token))return;
                        Bitmap image=null;
                        try{
                            byte[] b=source.fetch("cinema/cover/"+film.source+"/"+film.id,null);
                            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
                            BitmapFactory.decodeByteArray(b,0,b.length,o);
                            if(o.outWidth>0&&o.outHeight>0&&o.outWidth<=4096&&o.outHeight<=4096){
                                o.inJustDecodeBounds=false;o.inSampleSize=1;while(o.outWidth/o.inSampleSize>640||o.outHeight/o.inSampleSize>480)o.inSampleSize*=2;
                                o.inPreferredConfig=Bitmap.Config.RGB_565;image=BitmapFactory.decodeByteArray(b,0,b.length,o);
                            }
                        }catch(Exception ignoredFailure){}
                        Bitmap result=image;
                        runOnUiThread(()->{if(source==hub&&generation==viewerGeneration&&token.equals(source.token)){
                            loading.remove(film.key);
                            if(result!=null){
                                covers.put(film.key,result);
                                if(id==revision){notifyDataSetChanged();if(featured==film)feature(film);}
                                else if(page==DETAIL&&selected==film&&poster!=null)poster.setImageBitmap(result);
                            }
                        }});
                    });
                }
                View veil=new View(Cinema.this);
                veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,new int[]{0xff051019,0xba051019,0x00051019}));
                frame.addView(veil,new FrameLayout.LayoutParams(-1,dp(tileHeight*3/4),Gravity.BOTTOM));
                TextView title=text((film.saved?"★  ":"")+film.name,width>=1120?16:14,TEXT);
                title.setTypeface(Typeface.DEFAULT_BOLD);title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                title.setShadowLayer(3,0,1,0xcc000000);title.setPadding(dp(10),0,dp(10),dp(8));
                frame.addView(title,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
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
        index=Math.min(index,list.size()-1);feature(list.get(index));
        if(!openingTab)g.requestFocus();
        g.setSelection(index);
    }
    private void secondaryPage(String name){
        layout(DETAIL,"");selected=null;
        panel.removeAllViews();panel.setPadding(dp(28),0,dp(28),dp(18));
        libraryHeader(name,28);panel.addView(message);
    }
    private void search(){
        secondaryPage("Search");
        line("Search videos",24,TEXT);
        EditText input=field("Title, folder, format or description",query,false);
        contentEntry=input;
        fields(button(row(),"Find videos",()->{query=input.getText().toString().trim();index=filter=0;retain="";grid();}),input);
    }
    private ImageView poster;
    private String openKey(Hub h,Film film)throws Exception{
        return Library.openKey(h,film);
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
            if(id!=revision)return;
            scanningPoster=false;
            if(lounge!=null){browser.postDelayed(lounge.fetchArt,140);return;}
            if(page!=GRID)return;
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
                            int limit=meta!=null||(lounge!=null&&lounge.current==f)?640:360;
                            float ratio=Math.min(1f,Math.min((float)limit/w,limit*.75f/height));
                            if(Build.VERSION.SDK_INT>=27)b=m.getScaledFrameAtTime(us,2,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(height*ratio)));
                            else if((long)w*height<=2200000L)b=m.getFrameAtTime(us,2);
                            else return;
                            if(!Scenery.visible(b)){
                                if(Build.VERSION.SDK_INT<27||duration<12000||preview!=src)return;
                                b=m.getScaledFrameAtTime(Math.min(30000000L,duration*450L),2,
                                    Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(height*ratio)));
                                if(!Scenery.visible(b))return;
                            }
                            float scale=Math.min(1f,Math.min((float)limit/b.getWidth(),limit*.75f/b.getHeight()));
                            Bitmap frame=Bitmap.createScaledBitmap(b,Math.max(1,Math.round(scale*b.getWidth())),Math.max(1,Math.round(scale*b.getHeight())),true);
                            runOnUiThread(()->{
                                if(id==revision&&h==hub){
                                    f.duration=duration;covers.put(f.key,frame);
                                    if(lounge!=null)lounge.repaint(f);
                                    else if(meta!=null){meta.setText(metadata(f));poster.setImageBitmap(frame);}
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
        layout(DETAIL,"");
        new Showcase(true).start();
    }
    // Stay in the Cinema window. Some Android TV builds lose remote focus
    // when a second window opens in response to the hardware Menu key.
    private FrameLayout removal;
    private Runnable cancelRemoval;
    private void confirmRemoval(Film film){
        boolean browsing=page==GRID;
        if((!browsing&&(page!=DETAIL||film!=selected))||film==null||film.position<=0||hub==null||removal!=null)return;
        int id=revision;
        View origin=getCurrentFocus();
        FrameLayout root=(FrameLayout)findViewById(android.R.id.content);
        ViewGroup libraryView=(ViewGroup)root.getChildAt(0);
        int focusMode=libraryView.getDescendantFocusability(),access=libraryView.getImportantForAccessibility();
        FrameLayout overlay=new FrameLayout(this);
        removal=overlay;
        overlay.setBackgroundColor(0xc0050d0e);
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(28),dp(19),dp(28),dp(16));
        box.setBackground(box(0xff112328));box.setClickable(true);
        TextView heading=text("Remove from Continue watching?",23,TEXT);
        heading.setTypeface(Typeface.DEFAULT_BOLD);box.addView(heading);
        TextView name=text(film.name,18,MINT);
        name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);box.addView(name);
        box.addView(text("This clears your saved time on all your devices. The video stays in your library.",16,MUTED));
        LinearLayout controls=new LinearLayout(this);
        controls.setGravity(Gravity.END);box.addView(controls);
        cancelRemoval=()->{
            if(removal!=overlay)return;
            root.removeView(overlay);removal=null;cancelRemoval=null;
            libraryView.setDescendantFocusability(focusMode);
            libraryView.setImportantForAccessibility(access);
            if(origin!=null){origin.setFocusableInTouchMode(true);origin.requestFocus();}
        };
        overlay.setOnClickListener(v->cancelRemoval.run());
        button(controls,"Cancel",cancelRemoval);
        TextView confirm=button(controls,"Remove",()->{
            if(revision==id&&removal==overlay)removeFromContinue(film,browsing);
        });
        int width=Math.min(590,getResources().getConfiguration().screenWidthDp-52);
        overlay.addView(box,new FrameLayout.LayoutParams(dp(width),-2,Gravity.CENTER));
        root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        libraryView.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        libraryView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        confirm.setFocusableInTouchMode(true);confirm.requestFocus();
    }
    private void removeFromContinue(Film film,boolean browsing){
        if(film==null||film.position<=0||hub==null)return;
        Runnable restore=browsing?this::grid:this::details;
        Hub source=hub;
        String session=source.token;
        // Keep the old position until the hub confirms. Cancelling a submitted
        // write could offer Resume while the hub is already forgetting it.
        run("Removing from Continue watching…",()->{
            Library.Progress.remove(source,film,session);
            return film;
        },removed->{
            if(hub!=source||!session.equals(source.token)||(!browsing&&removed!=selected))return;
            removed.position=0;
            if(browsing&&"Continue watching".equals(shelfName)&&filter==0&&query.isEmpty()){
                // Keep the neighbouring cover selected when the row shrinks.
                List<Film> left=new ArrayList<>();
                int target=0;
                for(Film f:library.all){
                    if(f==removed)target=left.size();
                    if(f.position>0)left.add(f);
                }
                if(left.isEmpty()){shelfName="All videos";homeKey=removed.key;}
                else homeKey=left.get(Math.min(target,left.size()-1)).key;
                returnToTile=true;
            }
            restore.run();
            Toast.makeText(this,"Removed from Continue watching",Toast.LENGTH_SHORT).show();
        },restore,null,null);
    }
    private PlayQueue queue;
    // A temporary viewer can have the same name and media IDs as a saved home account.
    // Keep both their controls and their subtitle selections out of the saved profile.
    private final Bundle temporaryPlayback=new Bundle();
    private boolean temporary(){return hub!=null&&hub.tunnel;}
    private String preference(String key){return username+"."+key;}
    private boolean flag(String key){
        return temporary()?temporaryPlayback.getBoolean(key):prefs.getBoolean(preference(key),false);
    }
    private void setFlag(String key,boolean value){
        if(temporary())temporaryPlayback.putBoolean(key,value);
        else prefs.edit().putBoolean(preference(key),value).apply();
    }
    private int choice(String key){
        return temporary()?temporaryPlayback.getInt(key):prefs.getInt(preference(key),0);
    }
    private void setChoice(String key,int value){
        if(temporary())temporaryPlayback.putInt(key,value);
        else prefs.edit().putInt(preference(key),value).apply();
    }
    private boolean auto(){return flag("auto");}
    private int mode(){return choice("mode");}
    private void resetQueue(){queue=new PlayQueue(library.all,selected,mode());}
    private boolean showingSettings;
    private void settings(){
        showingSettings=true;
        layout(DETAIL,"Playback settings");
        playback(stack(row())).requestFocus();
        line(temporary()?"Play order    /    This session":"Play order    /    Saved on this TV",15,MINT);
        LinearLayout choices=row();
        for(int i=0;i<PlayQueue.MODES.length;i++){
            int pick=i;
            if(i==2)choices=row();
            button(choices,(mode()==i?"✓  ":"")+PlayQueue.MODES[i],()->{
                setChoice("mode",pick);resetQueue();details();
            });
        }
        line("Random shuffles the library once. Similar titles matches names before an episode or part number.",14,MUTED);
        if(selected.compatible&&selected.source.equals("disk")){
            line("Playback quality   /   Compatible uses a cached H.264 copy up to 1080p. The first preparation can take several minutes.",14,MUTED);
            LinearLayout quality=row();
            button(quality,(!preferCopy()?"✓  ":"")+"Auto · original first",()->{setFlag("preferCopy",false);settings();});
            button(quality,(preferCopy()?"✓  ":"")+"Compatible · up to 1080p",()->{setFlag("preferCopy",true);settings();});
        }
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
        return kind+"."+selected.key+"."+selected.size;
    }
    private int aspect(){return choice(videoPref("aspect"));}
    private void setCaptions(String track){
        String key=videoPref("track");
        if(temporary())temporaryPlayback.putString(key,track);
        else prefs.edit().putString(preference(key),track).apply();
    }
    private void loadCaptions(){
        String key=videoPref("track");
        String pick=temporary()?temporaryPlayback.getString(key,""):prefs.getString(preference(key),"");
        if("off".equals(pick)||selected.tracks.isEmpty())return;
        for(Captions.Track track:selected.tracks)if(track.name.equals(pick)){
            player.subtitles(track,null);return;
        }
        player.subtitles(selected.tracks.get(0),null);
    }
    private LinearLayout options(String title){
        partyBack=null;
        if(player!=null)player.party.onChange=null;
        menu.setLayoutParams(new FrameLayout.LayoutParams(-1,-1));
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
                setChoice(videoPref("aspect"),mode);
                player.aspect(mode);closeMenu();
            });
            if(i==aspect())first=b;
        }
        if(first!=null)selectFirst(first);
    }
    private void refreshSubtitles(LinearLayout list,TextView control){
        Hub source=hub;
        Film film=selected;
        control.setText("Checking…");
        control.setClickable(false);
        tasks.execute(()->{
            List<Captions.Track> found=new ArrayList<>();
            try{
                JSONArray files=new JSONArray(source.api("cinema/captions/"+film.id,null));
                for(int i=0;i<files.length();i++){
                    JSONObject f=files.getJSONObject(i);
                    found.add(new Captions.Track(f.getString("name"),"cinema/subtitle/"+f.getLong("id")));
                }
            }catch(Exception error){
                runOnUiThread(()->{
                    if(menu==null||list.getParent()!=menu||film!=selected||hub!=source)return;
                    control.setText("Retry refresh");
                    control.setClickable(true);
                    Toast.makeText(this,"Check access, update the hub or retry after scanning.",Toast.LENGTH_LONG).show();
                });
                return;
            }
            runOnUiThread(()->{
                if(menu==null||list.getParent()!=menu||film!=selected||hub!=source)return;
                film.tracks.clear();
                film.tracks.addAll(found);
                subtitleMenu();
                if(found.isEmpty())Toast.makeText(this,"Check the filename or try again in a few seconds.",Toast.LENGTH_SHORT).show();
            });
        });
    }
    private void subtitleMenu(){
        LinearLayout list=options("Subtitles    /    This video");
        TextView off=button(list,"Off",()->{
            setCaptions("off");
            player.subtitles(null,null);closeMenu();
        });
        for(Captions.Track track:selected.tracks){
            TextView item=button(list,track.name,()->{
                setCaptions(track.name);
                player.subtitles(track,null);closeMenu();
            });
            item.setSingleLine(true);item.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        if(selected.tracks.isEmpty())list.addView(text("No matching SRT or VTT in this folder.",14,MUTED));
        if(selected.source.equals("disk")){
            TextView refresh=button(list,"Refresh subtitles",()->{});
            refresh.setOnClickListener(v->refreshSubtitles(list,refresh));
        }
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
            partyBack=null;
            player.party.onChange=null;
            player.onReady=null;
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
    private static final int PARTY_LOBBY=22,PARTY_PICKER=23;
    private Runnable partyBack;
    private void selectPartyFilm(Film f){
        selected=f;retain=f.key;resetQueue();partyLobby();
    }
    private LinearLayout partyColumn(LinearLayout row,float weight,int bg){
        LinearLayout col=new LinearLayout(this);col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(box(bg));col.setPadding(dp(18),dp(14),dp(18),dp(12));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,weight);
        lp.setMarginEnd(dp(12));row.addView(col,lp);return col;
    }
    private TextView heading(LinearLayout col,String value,int size){
        TextView label=text(value,size,TEXT);label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setMaxLines(2);label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(label);return label;
    }
    private LinearLayout partyRow(LinearLayout parent){
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);parent.addView(row);return row;
    }
    private void partyLobby(){
        layout(PARTY_LOBBY,"Watch party");
        Film f=selected;
        LinearLayout cols=row();
        LinearLayout host=partyColumn(cols,1.16f,0xff102b2e);
        host.addView(text("HOST   /   UP TO SIX PEOPLE",13,MINT));
        ImageView art=new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if(covers.get(f.key)==null)art.setBackground(new Scenery(f.name));
        else art.setImageBitmap(covers.get(f.key));
        host.addView(art,new LinearLayout.LayoutParams(-1,dp(Math.min(138,getResources().getConfiguration().screenHeightDp/5))));
        heading(host,f.name,21);
        host.addView(text(f.format+(f.position>0?"   ·   Resume at "+Screen.time(f.position):"   ·   From the beginning"),14,MUTED));
        LinearLayout actions=partyRow(host);
        TextView start=button(actions,"Start watch party",()->play(f.position,""));
        button(actions,"Change video",this::partyPicker);
        host.addView(text("Get a private invite code. You choose when to press Play.",14,MUTED));
        LinearLayout guest=partyColumn(cols,1,0xff111f2b);
        guest.addView(text("JOIN A FRIEND",13,MINT));
        heading(guest,"Have an invite?",22);
        guest.addView(text("Enter the host’s ten digits. We’ll find the film on this hub.",15,MUTED));
        EditText code=partyField(guest,"Party code",true);
        TextView join=button(guest,"Join party",()->resolveInvite(code));
        fields(join,code);
        guest.addView(text("Everyone needs their own connection and access to the film. Use your phone for voice or chat.",14,MUTED));
        button(row(),"Back to details",this::details);
        selectFirst(start);
    }
    private void resolveInvite(EditText input){
        String code=input.getText().toString().trim();
        if(!code.matches("[0-9]{10}")){warn("Enter the ten digits from your host.");input.requestFocus();return;}
        Hub h=hub;
        run("Finding the invited video…",()->{
            try{
                return new JSONObject(h.api("party",new JSONObject().put("action","resolve").put("code",code))).getJSONObject("movie");
            }catch(Hub.Rejected error){
                // Earlier hubs can join only with the same movie already open.
                if(error.expired)throw error;
                throw new Hub.Rejected("Check the code and video access. On older hubs, play the same film and join from Down → Watch party.");
            }
        },movie->{
            for(Film f:library.all)if(f.id==movie.optLong("id")&&f.source.equals(movie.optString("source"))){
                selected=f;retain=f.key;resetQueue();play(0,code);return;
            }
            partyLobby();warn("Refresh Cinema and check that the owner has shared this film with you.");
        },this::partyLobby);
    }
    private void partyPicker(){
        layout(PARTY_PICKER,"Choose a video");
        LinearLayout search=row();
        EditText find=partyField(search,"Search videos or folders",false);
        find.setLayoutParams(new LinearLayout.LayoutParams(0,dp(46),1));
        button(search,"Cancel",this::partyLobby);
        GridView movies=new GridView(this);
        movies.setNumColumns(getResources().getConfiguration().screenWidthDp<860?2:3);
        movies.setHorizontalSpacing(dp(9));movies.setVerticalSpacing(dp(9));
        movies.setSelector(box(MINT));movies.setPadding(dp(4),dp(4),dp(4),dp(4));
        List<Film> films=new ArrayList<>(library.all);
        BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return films.size();}
            public Film getItem(int at){return films.get(at);}
            public long getItemId(int at){return at;}
            public View getView(int at,View old,ViewGroup owner){
                Film f=getItem(at);
                LinearLayout tile=new LinearLayout(Cinema.this);
                tile.setPadding(dp(4),dp(4),dp(4),dp(4));
                LinearLayout body=partyColumn(tile,1,f==selected?0xff17453d:PANEL);
                body.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(106)));
                heading(body,f.name,16);
                TextView folder=text((f==selected?"✓   ":"")+f.format+"   ·   "+f.folder,13,MINT);
                folder.setSingleLine(true);folder.setEllipsize(android.text.TextUtils.TruncateAt.END);body.addView(folder);
                return tile;
            }
        };
        movies.setAdapter(adapter);
        movies.setOnItemClickListener((parent,view,pos,id)->selectPartyFilm(films.get(pos)));
        find.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(android.text.Editable s){
                String q=s.toString().trim().toLowerCase(Locale.ROOT);films.clear();
                for(Film f:library.all)if((f.name+" "+f.folder).toLowerCase(Locale.ROOT).contains(q))films.add(f);
                adapter.notifyDataSetChanged();movies.setSelection(0);
                if(films.isEmpty())warn("No videos found. Try another name.");else message.setVisibility(View.GONE);
            }
        });
        find.setOnEditorActionListener((v,action,event)->{movies.requestFocus();return false;});
        panel.addView(movies,new LinearLayout.LayoutParams(-1,dp(Math.max(164,getResources().getConfiguration().screenHeightDp-180))));
        movies.requestFocus();movies.setSelection(Math.max(0,films.indexOf(selected)));
    }
    private void openPartyWhenReady(String invite){
        Screen screen=player;
        screen.waitingForParty=true;
        openOverlay();resumeVideo=false;
        LinearLayout wait=options("Watch party");
        heading(wait,selected.name,24);
        wait.addView(text(invite.isEmpty()?"Getting your invite ready…":"Joining your friends…",18,MINT));
        partyBack=()->screen.finish(false);
        selectFirst(button(wait,"Cancel",partyBack));
        screen.onReady=()->{
            if(player!=screen||menu==null)return;
            screen.party.send(invite.isEmpty()?"create":"join",invite,"",()->{
                if(player==screen&&menu!=null){screen.waitingForParty=false;partyMenu();}
            },()->{if(player==screen&&menu!=null)partyMenu();});
        };
    }
    private void partyLabel(TextView view,String label){
        // Polling must not interrupt the keyboard or trigger a new accessibility
        // announcement every second when nothing changed.
        if(!label.contentEquals(view.getText()))view.setText(label);
    }
    private void partyMenu(){partyMenu("");}
    private void partyMenu(String returnTo){
        if(menu==null||player==null)return;
        WatchParty party=player.party;
        JSONObject room=party.state;
        LinearLayout list=options("Watch party");
        if(room==null){
            heading(list,selected.name,22);
            TextView create=button(list,"Start watch party",()->party.send("create","","",this::partyMenu));
            list.addView(text("To join from playback, open the same video and enter the host’s ten digits.",15,MUTED));
            EditText code=partyField(list,"Party code",true);
            fields(button(list,"Join party",()->party.send("join",code.getText().toString(),"",this::partyMenu)),code);
            button(list,"Return to video",this::closeMenu);
            selectFirst(create);return;
        }
        LinearLayout columns=partyRow(list);
        LinearLayout controls=partyColumn(columns,1.1f,0xff112b2d);
        controls.addView(text("INVITE CODE",13,MINT));
        TextView code=heading(controls,party.formatted(),33);code.setLetterSpacing(.12f);
        controls.addView(text("Share privately. Friends on this hub open More → Watch party, enter these digits and choose Join party.",15,TEXT));
        heading(controls,selected.name,18);
        TextView people=text("",15,MINT);controls.addView(people);
        TextView phone=text("",14,MUTED);controls.addView(phone);
        LinearLayout tools=partyColumn(columns,1,0xff101e29);
        tools.addView(text("TOGETHER",13,MINT));
        TextView watch=button(tools,"Watch",()->{
            boolean start=party.host()&&!player.running();
            closeMenu();if(start)player.resumeMenu();
        });
        TextView chat=button(tools,"Chat",this::partyChat);
        TextView phoneButton=button(tools,"Connect phone",this::partyPhone);
        TextView peopleButton=button(tools,"People and controls",this::partyPeople);
        button(tools,"Playback settings",this::queueMenu);
        button(tools,party.host()?"End party":"Leave party",()->party.send("leave","","",this::closeMenu));
        list.addView(text("Press ↓ while watching to open your party. Back closes this panel.",14,MUTED));
        party.onChange=()->{
            JSONObject state=party.state;
            if(state==null){closeMenu();return;}
            JSONArray members=state.optJSONArray("people");
            List<String> names=new ArrayList<>();
            for(int i=0;i<members.length();i++){
                JSONObject p=members.optJSONObject(i);
                names.add(p.optString("user")+(p.optString("id").equals(state.optString("host"))?" (host)":""));
            }
            Collections.sort(names);
            partyLabel(people,names.size()+" of 6 connected   ·   "+android.text.TextUtils.join(", ",names));
            partyLabel(phone,state.optBoolean("linked")?"Your phone is connected":"Connect your phone to type or talk.");
            partyLabel(watch,party.host()&&!player.running()?"Play together":"Watch");
        };
        party.onChange.run();
        selectFirst(returnTo.equals("chat")?chat:returnTo.equals("phone")?phoneButton:returnTo.equals("people")?peopleButton:watch);
    }
    private void partyPhone(){
        WatchParty party=player.party;
        View origin=menu.getChildAt(0);
        party.send("pair","","",()->{
            if(menu==null||menu.getChildAt(0)!=origin||player==null||player.party!=party)return;
            LinearLayout qr=options("Connect your phone");
            partyBack=()->partyMenu("phone");
            LinearLayout row=partyRow(qr);
            try{
                int size=dp(Math.max(140,Math.min(290,getResources().getConfiguration().screenHeightDp-135)));
                ImageView image=new ImageView(this);image.setImageBitmap(party.qr(size));row.addView(image,new LinearLayout.LayoutParams(size,size));
            }catch(Exception e){row.addView(text("Request another QR code.",15,TEXT));}
            LinearLayout guide=partyColumn(row,1,0xff112b2d);
            heading(guide,"Chat or talk from your phone",20);
            guide.addView(text("Scan this private QR code with your own phone. Check the hub address before connecting. Use headphones for calls.",15,TEXT));
            guide.addView(text("To invite a friend, share the ten digits instead.",15,MUTED));
            TextView status=text("",16,MINT);guide.addView(status);
            long start=SystemClock.elapsedRealtime();
            party.onChange=()->{
                if(party.state==null){closeMenu();return;}
                long remaining=90-(SystemClock.elapsedRealtime()-start)/1000;
                partyLabel(status,party.state.optBoolean("linked")?"Phone connected":remaining>0?"Scan within "+((remaining+4)/5*5)+" seconds":"Code expired. Choose New code.");
            };
            party.onChange.run();
            LinearLayout actions=partyRow(guide);
            selectFirst(button(actions,"Done",partyBack));
            button(actions,"New code",this::partyPhone);
        });
    }
    private void partyChat(){
        if(player==null||menu==null||player.party.state==null)return;
        WatchParty party=player.party;
        LinearLayout chat=options("Party chat");
        partyBack=()->partyMenu("chat");
        menu.setLayoutParams(new FrameLayout.LayoutParams(dp(Math.min(456,getResources().getConfiguration().screenWidthDp*2/3)),-1,Gravity.END));
        LinearLayout quick=partyRow(chat);
        for(String reaction:new String[]{"♥","😂","👏","😮"})button(quick,reaction,()->party.send("chat",reaction,"",null));
        EditText input=partyField(chat,"Message the party",false);
        LinearLayout actions=partyRow(chat);
        TextView send=button(actions,"Send",()->{
            String draft=input.getText().toString();
            if(draft.trim().isEmpty()){input.requestFocus();return;}
            party.send("chat",draft,"",()->{
                if(input.isAttachedToWindow()&&draft.equals(input.getText().toString()))input.setText("");
            });
        });
        fields(send,input);
        button(actions,"Use phone",this::partyPhone);
        button(actions,"Watch",this::closeMenu);
        TextView log=text("",15,TEXT);
        log.setLineSpacing(dp(6),1);
        log.setFocusable(true);log.setPadding(dp(10),dp(8),dp(10),dp(8));
        log.setOnFocusChangeListener((v,on)->v.setBackground(box(on?0xff205250:PANEL)));
        log.setBackground(box(PANEL));
        log.setVerticalScrollBarEnabled(true);
        log.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
        chat.addView(log,new LinearLayout.LayoutParams(-1,dp(Math.max(110,getResources().getConfiguration().screenHeightDp-245))));
        final long[] latest={-1};
        party.onChange=()->{
            if(party.state==null){closeMenu();return;}
            JSONArray history=party.state.optJSONArray("messages");
            long id=history.length()==0?0:history.optJSONObject(history.length()-1).optLong("id");
            if(latest[0]==id)return;
            latest[0]=id;
            StringBuilder lines=new StringBuilder();
            for(int i=history.length()-1;i>=0;i--){
                JSONObject m=history.optJSONObject(i);
                if(lines.length()>0)lines.append("\n\n");
                lines.append(m.optString("user")).append("   ·   ").append(m.optString("text"));
            }
            int offset=log.getScrollY(),height=log.getLayout()==null?0:log.getLayout().getHeight();
            log.setText(lines.length()==0?"Send a message or choose a reaction. Replies will appear here.":lines.toString());
            if(offset>0)log.post(()->{if(log.getLayout()!=null)log.scrollTo(0,Math.max(0,offset+log.getLayout().getHeight()-height));});
        };
        party.onChange.run();
        selectFirst(input);
    }
    private void partyPeople(){
        if(menu==null||player==null||player.party.state==null)return;
        WatchParty party=player.party;
        JSONObject room=party.state;
        LinearLayout list=options("People and controls");
        partyBack=()->partyMenu("people");
        TextView back=button(list,"Back to party",partyBack);
        button(list,party.hidden?"Show chat during playback":"Hide chat during playback",()->{
            party.hidden=!party.hidden;party.hideNotice();partyPeople();
        });
        if(party.host())button(list,room.optBoolean("shared")?"Only host controls":"Allow guest controls",()->party.send("share","","",this::partyPeople));
        if(room.optBoolean("linked"))button(list,"Disconnect phone",()->party.send("unpair","","",this::partyPeople));
        JSONArray members=room.optJSONArray("people");
        for(int i=0;i<members.length();i++){
            JSONObject p=members.optJSONObject(i);String id=p.optString("id");
            LinearLayout row=partyRow(list);
            row.addView(text((p.optBoolean("voice")?"●  ":"")+p.optString("user")+(id.equals(room.optString("host"))?" · Host   ":"   "),16,MINT));
            if(party.host()&&!id.equals(room.optString("me"))){
                button(row,p.optBoolean("quiet")?"Allow call":"Mute",()->party.send("mute","",id,this::partyPeople));
                button(row,"Remove",()->party.send("remove","",id,this::partyPeople));
            }
        }
        party.onChange=()->{if(party.state==null)closeMenu();};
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
    private void openOverlay(){
        resumeVideo=player.party.state==null&&player.pauseForMenu();
        menu=new ScrollView(this);menu.setBackgroundColor(0xf0071820);
        player.addView(menu,new FrameLayout.LayoutParams(-1,-1));
    }
    private void queueMenu(){
        if(menu==null)openOverlay();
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
        if(player.party.state==null)button(controls,"Speed   ·   "+player.speed+"×",()->{
            LinearLayout choices=options("Playback speed");
            for(float rate:new float[]{.5f,.75f,1f,1.25f,1.5f,1.75f,2f}){
                TextView choice=button(choices,(rate==player.speed?"✓  ":"")+rate+"×",()->{player.speed(rate);closeMenu();});
                if(rate==player.speed)choice.requestFocus();
            }
        });
        button(controls,player.party.state==null?"Watch party":"Together · "+player.party.formatted(),this::partyMenu);
        button(list,"Return to video",this::closeMenu);
        selectFirst(focus==null?picture:focus);
    }
    private static final int PREPARE=12;
    private Runnable preparationBack;
    private void prepare(Film f,int pos,String together){
        boolean party=together!=null;
        layout(PREPARE,party?"Watch party":"Preparing compatible playback");
        preparationBack=party?this::partyLobby:this::details;
        line(f.name,20,MINT);
        line(!party?"The hub is preparing a compatible copy.":together.isEmpty()?
            "Preparing the film before we create your invite. You choose when to start playback.":
            "Preparing the film before joining. The host must keep the party open.",16,TEXT);
        ProgressBar meter=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        meter.setMax(100);meter.setIndeterminate(true);
        meter.setProgressTintList(android.content.res.ColorStateList.valueOf(MINT));
        meter.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(MINT));
        panel.addView(meter,new LinearLayout.LayoutParams(-1,dp(23)));
        TextView state=text("Checking the hub…",18,MINT);panel.addView(state);
        LinearLayout controls=row();
        selectFirst(button(controls,party?"Back to party":"Back to details",preparationBack));
        TextView stop=button(controls,"Stop conversion",()->{});
        stop.setVisibility(View.GONE);
        TextView tip=text("Back leaves this job running on the hub.",15,MUTED);panel.addView(tip);
        checkPrepared(hub,f,pos,together,revision,meter,state,SystemClock.elapsedRealtime(),stop,tip,true);
    }
    private void cancelConversion(Hub h,Film f,String token,int id){
        if(id!=revision||page!=PREPARE||h!=hub)return;
        Runnable restore=preparationBack;
        run("Stopping conversion…",()->h.api("cinema/compatible/cancel",f.json().put("cancelToken",token)),reply->{
            restore.run();
            Toast.makeText(this,"Conversion stopped. Original kept.",Toast.LENGTH_SHORT).show();
        },restore,null,null);
    }
    private void checkPrepared(Hub h,Film f,int pos,String together,int id,ProgressBar meter,TextView state,long started,TextView stop,TextView tip,boolean first){
        if(id!=revision||paused||page!=PREPARE||h!=hub)return;
        tasks.execute(()->{
            try{
                JSONObject result=new JSONObject(h.api("cinema/compatible",f.json().put("start",first)));
                String key=result.getString("key");long size=result.getLong("size");
                if(!key.isEmpty()&&(!key.matches("[0-9a-f]{64}")||size<=0))throw new java.io.IOException();
                runOnUiThread(()->{
                    if(id!=revision||paused||h!=hub){
                        if(!key.isEmpty())tasks.execute(()->stopPreview(h,key));
                        return;
                    }
                    if(key.isEmpty()){
                        int percent=result.optInt("percent",-1);
                        boolean waiting=result.optBoolean("waiting",false);
                        String cancel=result.optString("cancelToken");
                        boolean canStop=!waiting&&cancel.matches("[a-f0-9]{64}");
                        stop.setVisibility(canStop?View.VISIBLE:View.GONE);
                        if(canStop)stop.setOnClickListener(v->cancelConversion(h,f,cancel,id));
                        tip.setText(waiting?"Another film is converting. Back stops waiting.":canStop?
                            "Back leaves it running. Stop conversion cancels this copy for everyone waiting. The original stays safe.":
                            "Back leaves it running. Stopping requires hub 2.0.5 and the device that started the job or the local owner.");
                        meter.setIndeterminate(waiting||percent<0);
                        if(!meter.isIndeterminate())meter.setProgress(percent,true);
                        long seconds=(SystemClock.elapsedRealtime()-started)/1000;
                        state.setText((waiting?"Waiting for the hub":percent<0?"Preparing video":percent>=99?"Finishing video   ·   99%":"Converting   ·   "+percent+"%")
                            +String.format(Locale.ROOT,"     ·     %d:%02d elapsed",seconds/60,seconds%60));
                        browser.postDelayed(()->checkPrepared(h,f,pos,together,id,meter,state,started,stop,tip,false),1500);
                    }
                    else openScreen(h,f,key,size,pos,together,true);
                });
            }catch(Exception e){runOnUiThread(()->{
                if(id==revision){preparationBack.run();warn(e instanceof Hub.Rejected?e.getMessage():"Could not reach the hub. Try again.");}
            });}
        });
    }
    private boolean preferCopy(){return flag("preferCopy");}
    private void play(int pos){play(pos,null);}
    // null plays solo. An empty invite creates a room, ten digits join one.
    private void play(int pos,String together){
        pauseAudio();
        Hub h=hub;Film film=selected;
        if(film.compatible&&film.source.equals("disk")&&(preferCopy()||film.format.matches("AVI|FLV|WMV|MPG|MPEG"))){prepare(film,pos,together);return;}
        run("Opening video…",()->openKey(h,film),key->{
            if(paused){
                tasks.execute(()->{try{h.api("cinema/stop/"+key,new JSONObject());}catch(Exception ignored){}});
                details();return;
            }
            openScreen(h,film,key,film.size,pos,together,false);
        },this::details,this::details,key->new Thread(()->stopPreview(h,key),"Cancel video").start());
    }
    private void openScreen(Hub h,Film film,String key,long size,int pos,String together,boolean compatible){
            page=PLAYER;revision++;
            player=new Screen(this,h,film,key,size,pos,tasks,(error,completed)->{
                boolean canConvert=player!=null&&player.canConvert();
                player=null;
                partyBack=null;
                menu=null;
                if(error!=null&&canConvert&&!compatible&&!paused&&film.compatible&&film.source.equals("disk")){
                    prepare(film,film.position>0?film.position:pos,together);return;
                }
                if(completed&&error==null&&!paused&&auto())upNext();
                else{details();if(error!=null)warn(error);}
            });
            player.aspect(aspect());setContentView(player);loadCaptions();
            if(together!=null)openPartyWhenReady(together);
    }
    public void onBackPressed(){
        if(cancelRemoval!=null){cancelRemoval.run();return;}
        if(page==PROFILES){returnFromProfiles();return;}
        if(page==CONNECT&&adding){profiles();return;}
        if(page==WAIT){if(cancelWait!=null)cancelWait.run();return;}
        if(page==VERIFY||page==LOGIN){connect();return;}
        if(page==PARTY_PICKER){partyLobby();return;}
        if(page==PARTY_LOBBY){details();return;}
        if(page==PREPARE){preparationBack.run();return;}
        if(menu!=null){
            if(partyBack!=null)partyBack.run();else closeMenu();
            return;
        }
        if(page==NEXT||(page==DETAIL&&selected!=null&&showingSettings)){details();return;}
        if(page==MUSIC){if(status==null)music();else if(returnToShelf&&musicDesk!=null){returnToShelf=false;musicDesk.browse(albumMode);}else grid();return;}
        if(page==CAST){endCast();return;}
        if(page==PHONE){cancelPhone();return;}
        if(page==PLAYER){if(!player.dismissControls())player.finish(false);return;}
        if(page==DETAIL){grid();return;}
        if(page==GRID&&filter==3){filter=0;folders();return;}
        if(page==GRID&&filter==5){filter=0;series();return;}
        if(page==GRID&&(filter!=0||!query.isEmpty())){filter(0);return;}
        if(page==GRID){moveTaskToBack(true);return;}
        if(page==CONNECT){super.onBackPressed();return;}
        logout();
    }
    public boolean dispatchTouchEvent(MotionEvent e){
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN)cancelReconnect();
        return super.dispatchTouchEvent(e);
    }
    public boolean dispatchKeyEvent(KeyEvent e){
        if(reconnect!=null&&e.getAction()==KeyEvent.ACTION_DOWN){
            switch(e.getKeyCode()){
                case KeyEvent.KEYCODE_DPAD_UP:case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_LEFT:case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_CENTER:case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_BACK:cancelReconnect();break;
            }
        }
        if(removal!=null){
            if(e.getKeyCode()==KeyEvent.KEYCODE_MENU)return true;
            return super.dispatchKeyEvent(e);
        }
        if(page==GRID&&e.getKeyCode()==KeyEvent.KEYCODE_MENU&&!(getCurrentFocus() instanceof Category)){
            Film film=lounge!=null?lounge.current:cards!=null&&cards.hasFocus()?(Film)cards.getSelectedItem():null;
            if(film!=null&&film.position>0){
                if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0)confirmRemoval(film);
                return true;
            }
        }
        if(page==MUSIC&&musicDesk!=null){
            MusicDesk.Timeline bar=musicDesk.progress;
            if(e.getKeyCode()==KeyEvent.KEYCODE_MENU){
                if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0)bar.requestFocus();
                return true;
            }
            if(e.getKeyCode()==KeyEvent.KEYCODE_BACK&&bar.pending>=0){
                if(e.getAction()==KeyEvent.ACTION_UP){bar.pending=-1;updateAudio();}
                return true;
            }
        }
        if(remoteBrowser!=null&&remoteBrowser.key(e))return true;
        if(mirrorKey(e))return true;
        if(menu!=null)return super.dispatchKeyEvent(e);
        int key=e.getKeyCode();
        if(musicKey(e))return true;
        if(player!=null&&(key==KeyEvent.KEYCODE_DPAD_DOWN||key==KeyEvent.KEYCODE_MEDIA_NEXT||key==KeyEvent.KEYCODE_MEDIA_PREVIOUS)){
            if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0){
                player.endScan(true);
                if(key==KeyEvent.KEYCODE_DPAD_DOWN){
                    if(player.party.state!=null){openOverlay();partyMenu();}else queueMenu();
                }else jump(key==KeyEvent.KEYCODE_MEDIA_NEXT?1:-1);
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
            if(h!=null&&!h.token.isEmpty()&&!username.isEmpty()){
                String user=username,token=h.token;
                boolean active=lastInput!=0||player!=null&&player.running()||readySong&&radio.isPlaying();
                lastInput=0;
                if(active||page!=GRID)tasks.execute(()->{
                    if(!token.equals(h.token))return;
                    if(!active){hasSession(h,user,token);return;}
                    try{h.api("activity",new JSONObject());}
                    catch(Hub.Rejected denied){if(denied.expired)hasSession(h,user,token);}
                    catch(Exception ignored){}
                });
            }
            browser.postDelayed(this,10000);
        }
    };
    public void onUserInteraction(){super.onUserInteraction();lastInput=SystemClock.elapsedRealtime();}
    protected void onPause(){
        paused=true;
        if(reconnect!=null)browser.removeCallbacks(reconnect);
        if(lounge!=null)lounge.endTrailer();
        if(lounge!=null&&preview!=null)preview.close();
        if(page==PREPARE)preparationBack.run();
        browser.removeCallbacks(activityPulse);
        pauseAudio();
        if(page==NEXT)details();
        if(page==CAST)endCast();
        if(pending!=null)cancelPhone();
        browser.removeCallbacks(poll);
        if(player!=null)player.finish(false);
        super.onPause();
    }
    protected void onResume(){
        super.onResume();paused=false;
        if(reconnect!=null){
            browser.removeCallbacks(reconnect);
            browser.post(reconnect);
        }
        browser.postDelayed(activityPulse,10000);
        if(updates!=null)updates.resume();
        schedulePoll();
        if(lounge!=null)browser.postDelayed(lounge.fetchArt,300);
        browser.postDelayed(fillPosters,300);
    }
    public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(level>=TRIM_MEMORY_UI_HIDDEN||level==TRIM_MEMORY_RUNNING_CRITICAL)covers.evictAll();
        else if(level>=TRIM_MEMORY_RUNNING_LOW)covers.trimToSize(covers.maxSize()/2);
    }
    protected void onDestroy(){cancelReconnect();if(browserDialog!=null)browserDialog.dismiss();stopAudio();if(preview!=null)preview.close();lounge=null;revision++;tasks.shutdown();images.shutdownNow();super.onDestroy();}
}
