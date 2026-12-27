package local.hostia.tv;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import android.text.*;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;

// Local pointer stays responsive even while the PC is rendering.
final class RemoteBrowser extends ImageView {
    private final Activity activity;
    private final CastControls.Commands commands;
    private final Hub hub;
    private final String endpoint;
    private final Runnable stop;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final CastControls.Cursor cursor=new CastControls.Cursor();
    private boolean held=true,pressed;
    private long nextNotice;
    private volatile boolean closed;
    private Dialog dialog;
    RemoteBrowser(Activity a,Hub h,ExecutorService tasks,String path,Runnable end){
        super(a);activity=a;hub=h;endpoint=path.replace("cast/view/","cast/input/");stop=end;
        commands=new CastControls.Commands(tasks,android.os.SystemClock::elapsedRealtime);
        setScaleType(ScaleType.FIT_CENTER);setBackgroundColor(Color.BLACK);
        setFocusable(true);setContentDescription("TV browser. Menu for address and controls.");
    }
    void release(){closed=true;commands.close();if(dialog!=null)dialog.dismiss();setImageDrawable(null);}
    void suspendInput(boolean value){commands.suspend(value);}
    private float scale(){return Math.min(getWidth()/1280f,getHeight()/720f);}
    protected void onDraw(Canvas c){
        super.onDraw(c);float s=scale();c.save();c.translate((getWidth()-1280*s)/2,(getHeight()-720*s)/2);c.scale(s,s);
        pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(5);pen.setColor(Color.BLACK);c.drawCircle(cursor.x,cursor.y,10,pen);
        pen.setStrokeWidth(3);pen.setColor(0xff91ffde);c.drawCircle(cursor.x,cursor.y,10,pen);c.restore();
    }
    private void unavailable(){
        long now=android.os.SystemClock.elapsedRealtime();
        if(!closed&&now>=nextNotice){
            nextNotice=now+2500;
            Toast.makeText(activity,"Action unavailable. Try again.",Toast.LENGTH_SHORT).show();
        }
    }
    private void send(String action){send(action,"");}
    private void send(String action,String text){
        final int px=cursor.x,py=cursor.y;
        if(!commands.submit(false,()->{
            if(closed)return;
            try{hub.api(endpoint,new JSONObject().put("action",action).put("x",px).put("y",py).put("text",text));}
            catch(Exception e){post(this::unavailable);}
        }))unavailable();
    }
    private void type(boolean address){
        EditText field=new EditText(activity);field.setSingleLine(true);field.setSaveEnabled(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        dialog=new AlertDialog.Builder(activity).setTitle(address?"Website or search":"Type into the selected field").setView(field)
            .setPositiveButton(address?"Go":"Type",(d,i)->send(address?"go":"type",field.getText().toString()))
            .setNegativeButton("Cancel",null).show();
        field.requestFocus();dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }
    private void menu(){
        String[] labels={"Website or search","Type text","Enter","Backspace","Back","Forward","Reload","Play / Pause","Full screen video","New tab","Next tab","Close tab","Save bookmark for this session","Open next bookmark","End browser"};
        String[] ops={"","","enter","erase","back","forward","reload","play","fullscreen","new","next","close","bookmark","saved"};
        dialog=new AlertDialog.Builder(activity).setTitle("Hostia Browser · private session")
            .setItems(labels,(d,i)->{if(i<2)type(i==0);else if(i==14)stop.run();else send(ops[i]);}).show();
    }
    boolean key(KeyEvent e){
        int code=e.getKeyCode();boolean down=e.getAction()==KeyEvent.ACTION_DOWN;
        if(closed)return false;
        int repeat=e.getRepeatCount();
        switch(code){
        case KeyEvent.KEYCODE_DPAD_LEFT:case KeyEvent.KEYCODE_DPAD_RIGHT:
        case KeyEvent.KEYCODE_DPAD_UP:case KeyEvent.KEYCODE_DPAD_DOWN:
            if(down){
                String op=cursor.move(code==KeyEvent.KEYCODE_DPAD_LEFT?-1:code==KeyEvent.KEYCODE_DPAD_RIGHT?1:0,
                    code==KeyEvent.KEYCODE_DPAD_UP?-1:code==KeyEvent.KEYCODE_DPAD_DOWN?1:0,repeat,e.getEventTime());
                if(op!=null&&!op.equals("move"))send(op);
            }
            break;
        case KeyEvent.KEYCODE_DPAD_CENTER:case KeyEvent.KEYCODE_ENTER:
            if(down&&e.getRepeatCount()==0)held=false;
            if(down&&e.getRepeatCount()>=4&&!held){held=true;menu();}
            if(e.getAction()==KeyEvent.ACTION_UP&&!held&&!e.isCanceled())send("click");
            if(!down)held=true;
            break;
        case KeyEvent.KEYCODE_MENU:if(down&&e.getRepeatCount()==0)menu();break;
        case KeyEvent.KEYCODE_BACK:if(down&&e.getRepeatCount()==0)send("back");break;
        case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:case KeyEvent.KEYCODE_MEDIA_REWIND:
        case KeyEvent.KEYCODE_PAGE_UP:case KeyEvent.KEYCODE_PAGE_DOWN:
            if(down&&cursor.scroll(repeat,e.getEventTime()))
                send(code==KeyEvent.KEYCODE_MEDIA_REWIND||code==KeyEvent.KEYCODE_PAGE_UP?"up":"down");
            break;
        case KeyEvent.KEYCODE_MEDIA_PLAY:case KeyEvent.KEYCODE_MEDIA_PAUSE:
        case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:if(down&&e.getRepeatCount()==0)send("play");break;
        case KeyEvent.KEYCODE_DEL:if(down)send("erase");break;
        default:
            int ch=e.getUnicodeChar();if(ch<32||ch>126)return false;
            if(down)send("type",Character.toString((char)ch));
        }
        invalidate();return true;
    }
    public boolean onTouchEvent(MotionEvent e){
        float s=scale();if(closed||s<=0)return false;
        float x=(e.getX()-getWidth()/2f)/s+640,y=(e.getY()-getHeight()/2f)/s+360;
        if(x<0||x>=1280||y<0||y>=720||e.getActionMasked()==MotionEvent.ACTION_CANCEL){
            pressed=false;return false;
        }
        cursor.x=(int)x;cursor.y=(int)y;
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN)pressed=true;
        if(e.getActionMasked()==MotionEvent.ACTION_UP&&pressed){pressed=false;send("click");}
        invalidate();return true;
    }
    public boolean onGenericMotionEvent(MotionEvent e){
        if(e.getAction()==MotionEvent.ACTION_SCROLL){
            float amount=e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if(amount==0||!onTouchEvent(e))return false;
            if(cursor.scroll(1,e.getEventTime()))send(amount>0?"up":"down");
            return true;
        }
        return e.getAction()==MotionEvent.ACTION_HOVER_MOVE?onTouchEvent(e):super.onGenericMotionEvent(e);
    }
}
