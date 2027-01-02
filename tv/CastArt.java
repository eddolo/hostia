package local.hostia.tv;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Local, resolution-independent illustration shared by the Cast entry and waiting screens. */
final class CastArt extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean icon;
    CastArt(Context context,boolean icon){super(context);this.icon=icon;}
    private void ink(int color,float stroke){
        paint.setColor(color);paint.setStyle(stroke==0?Paint.Style.FILL:Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);paint.setStrokeCap(Paint.Cap.ROUND);
    }
    @Override protected void onDraw(Canvas c){
        float scale=Math.min(getWidth()/(icon?24f:246f),getHeight()/(icon?24f:110f));
        c.translate(getWidth()/2f,getHeight()/2f);c.scale(scale,scale);
        if(icon){
            c.translate(-12,-12);ink(Cinema.MINT,1.8f);
            c.drawRoundRect(2,3,22,20,2,2,paint);
            ink(0xff101c1e,0);c.drawRect(0,10,13,22,paint);
            ink(Cinema.MINT,1.8f);
            for(int r=2;r<12;r+=4)c.drawArc(2-r,20-r,2+r,20+r,270,90,false,paint);
            return;
        }
        c.translate(-123,-55);ink(0xffa4d3ca,2);
        c.drawRoundRect(102,9,239,89,6,6,paint);
        c.drawLine(170,90,170,98,paint);c.drawLine(148,98,192,98,paint);
        c.drawRoundRect(12,46,91,94,4,4,paint);c.drawLine(5,97,98,97,paint);
        ink(0xff204654,0);
        paint.setShader(new LinearGradient(109,15,224,83,0xff172c4c,0xff57bfaf,Shader.TileMode.CLAMP));
        c.drawRoundRect(108,15,233,83,3,3,paint);c.drawRoundRect(17,51,86,89,2,2,paint);
        paint.setShader(null);ink(0xffffe5a6,0);c.drawCircle(194,40,14,paint);
        Path p=new Path();p.moveTo(108,66);p.lineTo(139,41);p.lineTo(178,64);p.lineTo(211,42);
        p.lineTo(233,58);p.lineTo(233,83);p.lineTo(108,83);p.close();ink(0xff163746,0);c.drawPath(p,paint);
        p.reset();p.moveTo(108,76);p.lineTo(143,63);p.lineTo(181,76);p.lineTo(233,56);p.lineTo(233,83);p.lineTo(108,83);p.close();
        ink(0xff0a232c,0);c.drawPath(p,paint);
        ink(0xffc6ffec,0);p.reset();p.moveTo(45,60);p.lineTo(60,70);p.lineTo(45,80);p.close();c.drawPath(p,paint);
        ink(Cinema.MINT,2);p.reset();p.moveTo(40,37);p.quadTo(54,5,91,26);
        paint.setPathEffect(new DashPathEffect(new float[]{4,5},0));c.drawPath(p,paint);paint.setPathEffect(null);
        c.drawLine(91,26,86,16,paint);c.drawLine(91,26,80,28,paint);
    }
}
