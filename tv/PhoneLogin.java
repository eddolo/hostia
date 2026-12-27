package local.hostia.tv;
import android.graphics.Bitmap;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import org.json.JSONObject;

final class PhoneLogin {
    final JSONObject proof;
    final Bitmap qr;
    final String digits;
    final long until;
    final Hub h;
    final boolean remember,direct;
    PhoneLogin(Hub source,boolean persist,int pixels)throws Exception{
        if(source.tunnel)throw new Hub.Rejected("Temporary links require a viewer password and pairing code.");
        h=source;remember=persist;
        long start=android.os.SystemClock.elapsedRealtime();
        String response=h.api("tv/request",new JSONObject());
        direct=!response.isEmpty();
        JSONObject t=new JSONObject(direct?response:h.api("tv/start",new JSONObject()));
        until=start+1000L*Math.min(600,Math.max(1,t.optInt("seconds",180)));
        String id=t.getString("id");
        digits=t.getString("digits");
        if(!id.matches("[0-9a-f]{32}")||!digits.matches("[0-9]{6}"))throw new java.io.IOException();
        proof=new JSONObject().put("id",id).put("secret",t.getString("secret"));
        BitMatrix matrix=new QRCodeWriter().encode(h.origin+"/#tv="+id,BarcodeFormat.QR_CODE,pixels,pixels);
        int[] colors=new int[pixels*pixels];
        for(int y=0;y<pixels;y++)for(int x=0;x<pixels;x++)colors[y*pixels+x]=matrix.get(x,y)?0xff000000:0xffffffff;
        qr=Bitmap.createBitmap(colors,pixels,pixels,Bitmap.Config.ARGB_8888);
    }
    void cancel(){
        try{h.api("tv/cancel",proof);}catch(Exception ignored){}
    }
}
