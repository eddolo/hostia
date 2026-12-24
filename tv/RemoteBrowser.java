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
    private final ExecutorService worker;
    private final Hub hub;
    private final String endpoint;
    private final Runnable stop;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private float x=640,y=360;
    private boolean held;
    private volatile boolean closed;
    private Dialog dialog;
    RemoteBrowser(Activity a,Hub h,ExecutorService tasks,String path,Runnable end){
        super(a);activity=a;worker=tasks;hub=h;endpoint=path.replace("cast/view/","cast/input/");stop=end;
        setScaleType(ScaleType.FIT_CENTER);setBackgroundColor(Color.BLACK);
        setFocusable(true);setContentDescription("TV browser. Menu for address and controls.");
    }
    void release(){closed=true;if(dialog!=null)dialog.dismiss();setImageDrawable(null);}
    private float scale(){return Math.min(getWidth()/1280f,getHeight()/720f);}
    protected void onDraw(Canvas c){
        super.onDraw(c);float s=scale();c.save();c.translate((getWidth()-1280*s)/2,(getHeight()-720*s)/2);c.scale(s,s);
        pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(5);pen.setColor(Color.BLACK);c.drawCircle(x,y,10,pen);
        pen.setStrokeWidth(3);pen.setColor(0xff91ffde);c.drawCircle(x,y,10,pen);c.restore();
    }
    private void send(String action){send(action,"");}
    private void send(String action,String text){
        final int px=(int)x,py=(int)y;
        worker.execute(()->{
            if(closed)return;
            try{hub.api(endpoint,new JSONObject().put("action",action).put("x",px).put("y",py).put("text",text));}
            catch(Exception e){post(()->{if(!closed)Toast.makeText(activity,"Action unavailable. Try again.",Toast.LENGTH_SHORT).show();});}
        });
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
        float step=e.getRepeatCount()>8?32:e.getRepeatCount()>0?18:8;
        switch(code){
        case KeyEvent.KEYCODE_DPAD_LEFT:if(down)x=Math.max(0,x-step);break;
        case KeyEvent.KEYCODE_DPAD_RIGHT:if(down)x=Math.min(1279,x+step);break;
        case KeyEvent.KEYCODE_DPAD_UP:if(down)y=Math.max(0,y-step);break;
        case KeyEvent.KEYCODE_DPAD_DOWN:if(down)y=Math.min(719,y+step);break;
        case KeyEvent.KEYCODE_DPAD_CENTER:case KeyEvent.KEYCODE_ENTER:
            if(down&&e.getRepeatCount()==0)held=false;
            if(down&&e.getRepeatCount()>=4&&!held){held=true;menu();}
            if(!down&&!held&&!e.isCanceled())send("click");break;
        case KeyEvent.KEYCODE_MENU:if(down&&e.getRepeatCount()==0)menu();break;
        case KeyEvent.KEYCODE_BACK:if(down&&e.getRepeatCount()==0)send("back");break;
        case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:case KeyEvent.KEYCODE_MEDIA_REWIND:
            if(down&&e.getRepeatCount()%5==0)send(code==KeyEvent.KEYCODE_MEDIA_REWIND?"up":"down");break;
        case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:if(down&&e.getRepeatCount()==0)send("play");break;
        case KeyEvent.KEYCODE_DEL:if(down)send("erase");break;
        default:
            int ch=e.getUnicodeChar();if(ch<32||ch>126)return false;
            if(down)send("type",Character.toString((char)ch));
        }
        invalidate();return true;
    }
    public boolean onTouchEvent(MotionEvent e){
        float s=scale();if(s<=0)return false;
        x=Math.min(1279,Math.max(0,(e.getX()-getWidth()/2f)/s+640));
        y=Math.min(719,Math.max(0,(e.getY()-getHeight()/2f)/s+360));
        invalidate();if(e.getAction()==MotionEvent.ACTION_UP)send("click");return true;
    }
    public boolean onGenericMotionEvent(MotionEvent e){
        if(e.getAction()==MotionEvent.ACTION_SCROLL){send(e.getAxisValue(MotionEvent.AXIS_VSCROLL)>0?"up":"down");return true;}
        return e.getAction()==MotionEvent.ACTION_HOVER_MOVE?onTouchEvent(e):super.onGenericMotionEvent(e);
    }
}
