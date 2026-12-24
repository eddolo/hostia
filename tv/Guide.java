package local.hostia.tv;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.WebView;
import android.widget.*;
import java.io.*;

public class Guide extends Activity {
    public void onCreate(Bundle b){
        super.onCreate(b);
        LinearLayout panel=new LinearLayout(this);
        panel.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i;
        });
        panel.setOrientation(LinearLayout.VERTICAL);
        Button back=new Button(this);
        back.setText("Back to Hostia TV");
        back.setOnClickListener(v->finish());
        panel.addView(back);
        setContentView(panel);
        try(InputStream in=getAssets().open("Hostia-Guide.html")){
            WebView w=new WebView(this);
            w.getSettings().setAllowFileAccess(false);
            w.getSettings().setAllowContentAccess(false);
            w.getSettings().setBlockNetworkLoads(true);
            w.getSettings().setJavaScriptEnabled(true);
            w.setWebViewClient(new android.webkit.WebViewClient(){
                public void onPageFinished(WebView view,String url){
                    view.evaluateJavascript("(()=>{const d=document.getElementById('hostia-tv');if(d){d.open=true;d.scrollIntoView()}})()",null);
                }
            });
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] buf=new byte[8192]; int n;
            while((n=in.read(buf))!=-1)bytes.write(buf,0,n);
            w.loadDataWithBaseURL(null,bytes.toString("UTF-8"),"text/html","UTF-8",null);
            panel.addView(w);
        }catch(Exception e){Toast.makeText(this,"Use the standalone HTML guide.",Toast.LENGTH_LONG).show();}
    }
}
