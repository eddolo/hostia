package local.hostia.hub;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public class Home extends Activity {
    final int ink=0xff123538,green=0xff076d58;
    LinearLayout body;
    TextView status,note,power,camera;
    Button stopCamera,scanCamera;
    EditText password,repeat;
    Button start,stop,open,restore;
    static volatile boolean restoring;
    static volatile String recoveryNote="";
    File export;
    Handler h=new Handler(Looper.getMainLooper());
    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    void add(View v,int gap){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(gap);body.addView(v,p);
    }
    TextView text(String s,int size,int color,int gap){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setLineSpacing(dp(3),1);add(t,gap);return t;
    }
    EditText field(String hint){
        EditText e=new EditText(this);e.setHint(hint);e.setSingleLine(true);e.setSaveEnabled(false);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setTextSize(16);e.setTextColor(ink);e.setHintTextColor(0xff506567);add(e,10);return e;
    }
    Button action(String title,boolean main,View.OnClickListener listener){
        Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextSize(16);
        b.setTextColor(main?Color.WHITE:green);b.setOnClickListener(listener);
        GradientDrawable bg=new GradientDrawable();bg.setCornerRadius(dp(14));bg.setColor(main?green:Color.WHITE);
        b.setBackground(bg);b.setMinHeight(dp(50));b.setElevation(0);add(b,12);return b;
    }
    void say(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    File data(){return new File(getFilesDir(),"hostia");}
    boolean fresh(){return !new File(data(),"hub.sqlite3").exists();}
    void option(String key,String title){
        Switch s=new Switch(this);
        s.setText(title);s.setTextSize(16);s.setTextColor(ink);s.setMinHeight(dp(48));s.setSwitchPadding(dp(12));
        s.setChecked(Hosting.enabled(this,key));
        s.setOnCheckedChangeListener((v,checked)->{
            Hosting.set(this,key,checked);
            if(checked&&key.equals("remind")&&Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},4);
        });
        add(s,4);
    }
    public void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(0xfff2f6f4);
        body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24),dp(24),dp(24),dp(42));
        scroll.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());return i;
        });
        scroll.addView(body);setContentView(scroll);
        text("HOSTIA    /    PHONE SERVER",12,green,10).setLetterSpacing(.12f);
        status=text("",31,ink,8);status.setTypeface(Typeface.DEFAULT_BOLD);
        note=text("",16,ink,12);
        password=field("Hub unlock phrase");
        repeat=field("Repeat unlock phrase");
        start=action("Start hub",true,v->startHub());
        restore=action("Restore encrypted backup",false,v->{
            if(restoring||!fresh()||HubService.active||HubService.pending!=null)return;
            try{
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),9);
            }catch(ActivityNotFoundException e){say("Install a document picker to select a backup.");}
        });
        open=action("Open dashboard",true,v->{
            String key=HubService.claim;
            if(key.isEmpty())return;
            try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("http://127.0.0.1:47831/#setup="+key)));}
            catch(ActivityNotFoundException e){say("Install a trusted web browser first.");}
        });
        stop=action("Stop hub",false,v->stopService(new Intent(this,HubService.class)));
        text("Background hosting",19,ink,24).setTypeface(Typeface.DEFAULT_BOLD);
        option("awake","Stay awake while plugged in");
        option("remind","Remind me after reboot");
        power=text("",14,green,6);
        text("The screen can turn off. Keeping the CPU awake uses extra power. After a restart, unlock your hub manually.",14,ink,6);
        text("Cinema and Music",19,ink,24).setTypeface(Typeface.DEFAULT_BOLD);
        text("Copy one video or song into this app’s Cinema folder. Anyone you share that folder with can play it. These copies use phone space outside hub encryption and backups. Keep your originals.",15,ink,6);
        action("Import video or song",false,v->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"video/*","audio/*"});
            try{startActivityForResult(i,8);}catch(Exception e){say("No file picker available.");}
        });
        text("Camera backup",19,ink,24).setTypeface(Typeface.DEFAULT_BOLD);
        text("Copy photos from one folder into the private Phone camera album on this hub while it runs. Keep a separate copy off this phone.",15,ink,6);
        camera=text("",14,green,8);
        action("Choose photo folder",false,v->{
            try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),7);}
            catch(ActivityNotFoundException e){say("Use Add photos in the dashboard.");}
        });
        scanCamera=action("Scan now",false,v->CameraCopy.scanNow());
        stopCamera=action("Stop camera backup",false,v->CameraCopy.select(this,null,false));
        text("Backup & recovery",19,ink,28).setTypeface(Typeface.DEFAULT_BOLD);
        text("Create a backup in the dashboard first. Save it off this phone before clearing data or uninstalling.",15,ink,6);
        action("Export latest backup",false,v->choose());
        action("Help & troubleshooting",false,v->startActivity(new Intent(this,Guide.class)));
        text("Hostia 2.0.4   ·   Personal edition",13,green,20);
        if(saved!=null && saved.getString("file")!=null)export=new File(data(),"Backups/"+saved.getString("file"));
    }
    protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);if(export!=null)b.putString("file",export.getName());}
    void startHub(){
        if(restoring||HubService.active||HubService.pending!=null)return;
        recoveryNote="";
        String pass=password.getText().toString();
        int n=pass.codePointCount(0,pass.length());
        if(n<16||n>128||pass.trim().isEmpty()||pass.contains("\n")||pass.contains("\r")||pass.indexOf(0)>=0){say("Use 16–128 characters on one line.");return;}
        if(fresh()&&!pass.contentEquals(repeat.getText())){say("Unlock phrases do not match.");return;}
        HubService.pending=pass.getBytes(StandardCharsets.UTF_8);
        password.setText("");repeat.setText("");
        Intent i=new Intent(this,HubService.class);
        if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},4);
    }
    Runnable poll=new Runnable(){public void run(){
        boolean running=HubService.active;
        status.setText(restoring?"Checking backup…":HubService.state);
        restore.setVisibility(!running&&fresh()&&!restoring?View.VISIBLE:View.GONE);
        boolean enabled=!CameraCopy.folder(Home.this).isEmpty();
        boolean ready=running&&!HubService.claim.isEmpty();
        String scope=CameraCopy.nested(Home.this)?"Including subfolders":"Selected folder only";
        String cameraState=!enabled?"Off":scope+"\n"+(ready?CameraCopy.summary():"Paused until you start the hub");
        if(!cameraState.contentEquals(camera.getText()))camera.setText(cameraState);
        scanCamera.setVisibility(enabled&&ready?View.VISIBLE:View.GONE);
        scanCamera.setEnabled(CameraCopy.idle());
        stopCamera.setVisibility(enabled?View.VISIBLE:View.GONE);
        boolean blocked=Hosting.enabled(Home.this,"remind")&&!getSystemService(NotificationManager.class).areNotificationsEnabled();
        power.setText((running?Hosting.Power.status:"Hub stopped")+(blocked?" · Enable notifications for reminders":""));
        String message=restoring?"Keep Hostia open while it copies and checks the encrypted database.":
            !recoveryNote.isEmpty()&&!running?recoveryNote:
            running?"Use a trusted browser for setup. Sharing stays off until you enable it in Network. Keep this phone on trusted Wi-Fi.":
            fresh()?"Create an unlock phrase for encrypted storage. Save it somewhere safe. You’ll need it at every start. There’s no reset.":"Enter your storage phrase to unlock this hub. Your account password goes in the dashboard.";
        if(!message.contentEquals(note.getText()))note.setText(message);
        for(View v:new View[]{password,start})v.setVisibility(running||restoring?View.GONE:View.VISIBLE);
        repeat.setVisibility(!running&&!restoring&&fresh()?View.VISIBLE:View.GONE);
        open.setVisibility(running&&!HubService.claim.isEmpty()?View.VISIBLE:View.GONE);
        stop.setVisibility(running?View.VISIBLE:View.GONE);
        h.postDelayed(this,600);
    }};
    protected void onResume(){super.onResume();poll.run();}
    protected void onPause(){h.removeCallbacks(poll);super.onPause();}
    void choose(){
        export=null;
        File[] files=new File(data(),"Backups").listFiles();
        if(files!=null)for(File f:files)if(f.isFile()&&f.getName().endsWith(".sqlite3")&&(export==null||f.lastModified()>export.lastModified()))export=f;
        if(export==null){say("No completed backup. In the dashboard choose Backups → Back up now.");return;}
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,export.getName()),1);
    }
    private void confirmRestore(Uri uri){
        if(!"content".equals(uri.getScheme())||!fresh()||restoring)return;
        EditText phrase=new EditText(this);
        phrase.setHint("Original hub unlock phrase");
        phrase.setSingleLine(true);
        phrase.setSaveEnabled(false);
        phrase.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Restore this hub?")
            .setMessage("Use your own encrypted Hostia export. This restores accounts and saved data. Linked media stays separate. You’ll need the original owner login.")
            .setView(phrase).setNegativeButton("Cancel",null).setPositiveButton("Restore",null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String input=phrase.getText().toString();
            int length=input.codePointCount(0,input.length());
            if(length<16||length>128||input.trim().isEmpty()||input.contains("\n")||input.contains("\r")){
                phrase.setError("Use the original 16–128 character unlock phrase.");return;
            }
            if(!fresh()||restoring||HubService.active||HubService.pending!=null){dialog.dismiss();return;}
            restoring=true;
            password.setText("");repeat.setText("");phrase.setText("");dialog.dismiss();
            byte[] secret=input.getBytes(StandardCharsets.UTF_8);
            new Thread(()->restoreBackup(uri,secret),"Hostia restore").start();
        });
    }
    private void restoreBackup(Uri uri,byte[] secret){
        File stage=null;
        java.lang.Process check=null;
        String failure="Cannot read this backup. Choose a complete local export and check free space.";
        try{
            File dir=data();
            if(!dir.isDirectory()&&!dir.mkdir())throw new IOException();
            // Match the Rust hub's private directory mode before staging any data.
            android.system.Os.chmod(dir.getAbsolutePath(),0700);
            stage=File.createTempFile("restore-",".part",dir);
            try(InputStream in=getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(stage)){
                if(in==null)throw new IOException();
                byte[] buf=new byte[131072];
                long remaining=dir.getUsableSpace()-134217728L;
                int n;
                while((n=in.read(buf))!=-1){
                    remaining-=n;
                    if(n==0||remaining<0)throw new IOException();
                    out.write(buf,0,n);
                }
                out.getFD().sync();
            }
            failure="Restore failed. Check the original phrase, encrypted backup and available space. Your export is unchanged.";
            ProcessBuilder pb=new ProcessBuilder(getApplicationInfo().nativeLibraryDir+"/libhostia.so",
                    "--restore-phone",stage.getName());
            pb.environment().put("XDG_DATA_HOME",getFilesDir().getAbsolutePath());
            pb.environment().put("TMPDIR",getCacheDir().getAbsolutePath());
            check=pb.redirectErrorStream(true).start();
            try(OutputStream pipe=check.getOutputStream()){
                pipe.write(secret);pipe.write(10);
            }
            java.util.Arrays.fill(secret,(byte)0);
            try(InputStream log=check.getInputStream()){
                byte[] buffer=new byte[1024];
                while(log.read(buffer)!=-1){}
            }
            if(check.waitFor()!=0||fresh())throw new IOException();
            recoveryNote="Backup restored. Enter the original unlock phrase and start the hub, then sign in with your existing account.";
        }catch(Exception e){recoveryNote=failure;}
        finally{
            java.util.Arrays.fill(secret,(byte)0);
            if(check!=null)check.destroy();
            if(stage!=null)stage.delete();
            restoring=false;
        }
    }
    private void importMedia(Uri uri){
        if(!"content".equals(uri.getScheme())){say("Choose a local media file.");return;}
        new Thread(()->{
            File temp=null;
            try{
                String name;
                String column=android.provider.OpenableColumns.DISPLAY_NAME;
                try(android.database.Cursor c=getContentResolver().query(uri,new String[]{column},null,null,null)){
                    if(c==null||!c.moveToFirst())throw new IOException();
                    name=c.getString(0);
                }
                if(name==null||name.length()>160||name.startsWith(".")||name.startsWith("$")||name.matches("(?s).*[\\\\/\\p{Cc}\\p{Cf}].*"))throw new IOException();
                boolean song=name.matches("(?i).+\\.(mp3|m4a|aac|flac|ogg|opus|wav)");
                if(!song&&!name.matches("(?i).+\\.(mp4|m4v|webm|mov|ogv|avi|mkv|mpg|mpeg|wmv|ts|m2ts|3gp|flv)"))throw new IOException();
                File root=new File(getFilesDir(),"Cinema");
                File dir=song?new File(root,"Music"):root;
                if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
                File target=new File(dir,name);
                if(target.exists()||!dir.getCanonicalFile().equals(target.getCanonicalFile().getParentFile()))throw new IOException();
                temp=File.createTempFile(".import-",".part",dir);
                try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(temp)){
                    if(in==null)throw new IOException();
                    byte[] buf=new byte[131072];int n;long remaining=dir.getUsableSpace()-134217728L;
                    while((n=in.read(buf))!=-1){remaining-=n;if(remaining<0)throw new IOException();out.write(buf,0,n);}
                }
                synchronized(Home.class){
                    if(temp.length()==0||target.exists()||!temp.renameTo(target))throw new IOException();
                }
                temp=null;
                runOnUiThread(()->say("Imported. Refresh Cinema on the dashboard."));
            }catch(Exception e){runOnUiThread(()->say("Check the file type, duplicate name and free space."));}
            finally{if(temp!=null)temp.delete();}
        },"Cinema import").start();
    }
    protected void onActivityResult(int req,int result,Intent intent){
        super.onActivityResult(req,result,intent);
        if(req==9&&result==RESULT_OK&&intent!=null&&intent.getData()!=null){
            confirmRestore(intent.getData());return;
        }
        if(req==8&&result==RESULT_OK&&intent!=null&&intent.getData()!=null){
            importMedia(intent.getData());return;
        }
        if(req==7 && result==RESULT_OK && intent!=null && intent.getData()!=null){
            Uri tree=intent.getData();
            if(!"content".equals(tree.getScheme())||!android.provider.DocumentsContract.isTreeUri(tree)){
                say("Select a local photo folder.");return;
            }
            CheckBox nested=new CheckBox(this);
            nested.setText("Include subfolders");
            nested.setChecked(false);
            new AlertDialog.Builder(this).setTitle("Enable automatic photo copies?")
                .setMessage("Every minute, copy JPEG, PNG and WebP images up to 32 MiB to this hub’s private Phone camera album. Photos may contain location data. Include subfolders only if you want their photos in this album too. Hostia skips names starting with a dot and folders containing .nomedia.")
                .setView(nested)
                .setNegativeButton("Cancel",null).setPositiveButton("Enable",(d,w)->{
                    try{CameraCopy.select(this,tree,nested.isChecked());}catch(Exception e){say("Select a local folder that permits ongoing read access.");}
                }).show();
            return;
        }
        if(req!=1||result!=RESULT_OK||intent==null||intent.getData()==null||export==null)return;
        final File source=export;
        new Thread(()->{
            try(InputStream in=new FileInputStream(source);OutputStream out=getContentResolver().openOutputStream(intent.getData(),"wt")){
                if(out==null)throw new IOException();
                byte[] buf=new byte[65536];int n;
                while((n=in.read(buf))!=-1)out.write(buf,0,n);
            }catch(Exception e){runOnUiThread(()->say("Export failed. Keep the original and try another folder."));return;}
            runOnUiThread(()->say("Backup exported. Verify it on another device."));
        }).start();
    }
}
