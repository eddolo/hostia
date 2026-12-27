package local.hostia.tv;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import java.util.Random;

/** Local artwork for titles without a cover or a usable video frame. Drawn locally on the UI thread. */
final class Scenery extends Drawable {
    // Sky, horizon, light, far ridge, midground, foreground.
    private static final int[][] PALETTES={
        {0xff313384,0xffff8e74,0xffffdf89,0xffa35474,0xff522e62,0xff161839},
        {0xff172365,0xff36d9c8,0xffc5fff7,0xff338eac,0xff135077,0xff071b3c},
        {0xff2c2156,0xffee6cb2,0xffffbd9b,0xff9e4d9b,0xff443881,0xff161739},
        {0xff106095,0xfff4ba7b,0xffffefbd,0xffc97e61,0xff914546,0xff421f38},
        {0xff1b174c,0xff8079f9,0xfff4ddff,0xff5a51b3,0xff32266c,0xff121533},
        {0xff084f62,0xffa1ebb5,0xfffff0ac,0xff549da2,0xff157481,0xff053240},
    };
    // Reuse rasterised artwork as the grid recycles cells. A tile costs 99 KiB.
    // Large backgrounds are drawn once into their view, never into this cache.
    private static final android.util.LruCache<Integer,Bitmap> tiles=new android.util.LruCache<>(32);
    private final int[] colors;
    private final int seed;
    private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape=new Path();
    Scenery(String key){
        int h=key.hashCode()*0x9e3779b9;
        seed=h^(h>>>16);
        colors=PALETTES[(seed&0x7fffffff)%PALETTES.length];
    }
    private void color(int value){brush.setShader(null);brush.setColor(value);}
    private void gradient(float from,float to,int a,int b){
        brush.setShader(new LinearGradient(0,from,0,to,a,b,Shader.TileMode.CLAMP));
        brush.setAlpha(255);
    }
    @Override public void draw(Canvas c){
        Rect bounds=getBounds();
        if(bounds.isEmpty())return;
        if(bounds.width()<bounds.height()*4&&bounds.width()<700){
            Bitmap b=tiles.get(seed);
            if(b==null){
                b=Bitmap.createBitmap(304,168,Bitmap.Config.RGB_565);
                paint(new Canvas(b),new Rect(0,0,304,168));
                tiles.put(seed,b);
            }
            brush.setShader(null);brush.setFilterBitmap(true);brush.setAlpha(255);
            c.drawBitmap(b,null,bounds,brush);
        }else paint(c,bounds);
    }
    private void paint(Canvas c,Rect bounds){
        int save=c.save();
        c.clipRect(bounds);
        c.translate(bounds.left,bounds.top);
        // Widen the sky in the title strip without stretching the sun or the landscape.
        float unit=Math.max(bounds.height()/204f,bounds.width()/840f);
        float w=bounds.width()/unit, h=bounds.height()/unit;
        c.scale(unit,unit);
        c.translate(0,(h-204)*.5f);
        Random rng=new Random(seed);
        int[] p=colors;
        gradient(0,130,p[0],p[1]);
        c.drawRect(0,0,w,204,brush);
        int kind=(seed>>>5)%4;
        float x=w*(.62f+.18f*rng.nextFloat()), y=72+rng.nextInt(25);
        color(0xadffffff);
        for(int i=0;i<36;i++)c.drawCircle(rng.nextFloat()*w,rng.nextFloat()*85,.35f+rng.nextFloat()*.9f,brush);
        gradient(y-42,y+40,p[2],p[1]);
        c.drawCircle(x,y,kind==2?46:35,brush);
        if(kind==2){
            int tilt=c.save();c.rotate(-18,x,y);
            color(0x8afff4d7);c.drawOval(x-98,y+4,x+98,y+10,brush);c.restoreToCount(tilt);
        }
        for(int layer=0;layer<2;layer++){
            float base=120+layer*12;
            color(p[3+layer]);shape.reset();shape.moveTo(0,146);
            for(float i=0;i<w+90;){
                float next=i+30+rng.nextInt(58);
                float peak=base-10-rng.nextInt(layer==0?53:34);
                shape.lineTo(i,base-rng.nextInt(18));
                shape.lineTo(i+(next-i)*.55f,peak);
                if(kind==3)shape.lineTo(next-6,peak-2);
                i=next;
            }
            shape.lineTo(w,base);shape.lineTo(w,146);shape.close();c.drawPath(shape,brush);
        }
        if(kind==1){
            for(float i=0;i<w;i+=16){
                float top=61+rng.nextInt(64);
                color(p[4]);c.drawRect(i,top,i+15,141,brush);
                color(0xc3ffdf99);
                for(float row=top+5;row<133;row+=6)if(rng.nextBoolean())c.drawRect(i+3,row,i+8,row+2,brush);
            }
        }
        gradient(138,204,p[1],p[4]);c.drawRect(0,138,w,204,brush);
        color(0x9dfff5c2);
        for(int i=0;i<24;i++){
            float a=x+rng.nextFloat()*56-28,b=140+rng.nextFloat()*55;
            c.drawRect(a-10,b,a+6+rng.nextInt(20),b+1.3f,brush);
        }
        color(p[5]);shape.reset();shape.moveTo(0,118);
        shape.lineTo(w*.24f,156);shape.lineTo(w*.31f,160);shape.lineTo(w*.62f,204);
        shape.lineTo(w,149);shape.lineTo(w,204);shape.lineTo(0,204);shape.close();c.drawPath(shape,brush);
        if(kind==0||kind==2)for(int i=0;i<12;i++){
            float left=rng.nextFloat()*w*.24f,base=126+left/w*160;
            float size=18+rng.nextInt(35);shape.reset();
            shape.moveTo(left-10,base);shape.lineTo(left,base-size);shape.lineTo(left+10,base);
            shape.close();c.drawPath(shape,brush);
        }
        c.restoreToCount(save);
    }
    /** Ignore near-black opening frames only. Explicit artwork is always respected. */
    static boolean visible(Bitmap b){
        if(b==null)return false;
        int lit=0;
        for(int y=1;y<10;y++)for(int x=1;x<16;x++){
            int rgb=b.getPixel(b.getWidth()*x/16,b.getHeight()*y/10);
            if(Color.red(rgb)+2*Color.green(rgb)+Color.blue(rgb)>112&&++lit>=8)return true;
        }
        return false;
    }
    @Override public int getOpacity(){return PixelFormat.OPAQUE;}
    @Override public void setAlpha(int value){}
    @Override public void setColorFilter(ColorFilter value){}
}
