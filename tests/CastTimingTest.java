package local.hostia.tv;
public final class CastTimingTest {
    // 24 kHz, mono, 16-bit. The final byte stands in for a JPEG.
    static byte[] packet(int ms) { return new byte[8+48*ms+1]; }
    static void send(CastTiming clock,int ms,int queued,long now) {
        clock.put(packet(ms),8+48*ms,48*ms,now,queued);
    }
    static int sound(CastTiming clock,long now){
        int[] total={0};
        clock.play(now,(samples,offset,n)->{total[0]+=n;return n;});
        return total[0];
    }
    static byte[] framed(String tag,int audio){
        java.nio.ByteBuffer frame=java.nio.ByteBuffer.allocate((tag.equals("HTB1")?4:8+audio)+4);
        frame.put(tag.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        if(!tag.equals("HTB1"))frame.putInt(audio);
        frame.position(frame.capacity()-4);
        return frame.putInt(0xffd8ff00).array();
    }
    static void reject(byte[] bytes){
        try{new CastTiming.Packet(bytes);throw new AssertionError("Malformed Cast envelope accepted");}
        catch(IllegalArgumentException expected){}
    }
    static void envelopes(){
        CastTiming.Packet jpeg=new CastTiming.Packet(new byte[]{-1,-40,-1,0});
        assert !jpeg.browser&&!jpeg.pointer&&jpeg.pcm==-1&&jpeg.offset==0;
        CastTiming.Packet browser=new CastTiming.Packet(framed("HTB1",0));
        assert browser.browser&&browser.offset==4;
        CastTiming.Packet audio=new CastTiming.Packet(framed("HTA1",24000));
        assert !audio.pointer&&audio.pcm==24000&&audio.offset==24008;
        CastTiming.Packet point=new CastTiming.Packet(framed("HTP1",0));
        assert point.pointer&&point.offset==8;
        reject(new byte[0]);
        reject(framed("HTA1",1));
        reject(framed("HTP1",24002));
        reject(framed("HTX1",4));
        byte[] invalid=framed("HTA1",4);
        java.nio.ByteBuffer.wrap(invalid).putInt(4,-1);
        reject(invalid);
        java.nio.ByteBuffer.wrap(invalid).putInt(4,8);
        reject(invalid);
    }
    public static void main(String[] args) {
        CastTiming t=new CastTiming();
        t.reset(0);
        send(t,100,0,0);
        assert sound(t,0)==4800;
        assert t.picture(99)==null;
        assert t.picture(100).due==100;
        // The previous 100 ms played out. Only 20 ms remain in this new packet.
        send(t,20,0,120);
        assert t.picture(139)==null;
        assert t.picture(140)!=null : "picture held after audio drained";
        t.reset(0);
        send(t,40,60,500);
        assert t.picture(599)==null;
        assert t.picture(600)!=null;
        t.reset(50);
        send(t,40,0,1000);
        assert sound(t,1000)==1920 && t.picture(1089)==null;
        assert t.picture(1090)!=null;
        t.reset(-50);
        send(t,40,0,2000);
        assert t.picture(2040)!=null && sound(t,2049)==0;
        assert sound(t,2050)==1920;
        t.reset(0);
        send(t,500,0,3000);
        assert sound(t,3000)==6144;
        assert t.picture(3128)!=null;
        send(t,10,0,3200);
        assert sound(t,3400)==0;
        t.put(new byte[7],0,-1,3700,0);
        assert t.picture(3700).data.length==7;
        t.reset(500);
        send(t,20,0,4000);
        t.reset(0);
        assert sound(t,4500)==0 && t.picture(4600)==null;
        // A partial write must resume from the unwritten offset. A stalled
        // audio sink must not hold the picture or cause a busy loop.
        send(t,40,0,5000);
        assert t.play(5000,(bytes,start,n)->{assert start==0&&n==1920;return 480;})==5;
        assert t.play(5005,(bytes,start,n)->{assert start==480&&n==1440;return 0;})==5;
        assert t.pictureWait(5005)==35;
        send(t,20,5,5005);
        assert t.play(5010,(bytes,start,n)->{
            assert (start==480&&n==1440)||(start==0&&n==960);return n;
        })==Long.MAX_VALUE;
        assert t.picture(5040).due==5040;
        assert t.pictureWait(5040)==20;
        assert t.picture(5060).due==5060;
        // A burst of due pictures only decodes the latest, with no later
        // network packet needed to flush either stream.
        t.reset(100);
        for(long now=6000;now<=6040;now+=20){
            send(t,20,0,now);
            assert sound(t,now)==960;
        }
        assert t.picture(6119)==null;
        assert t.picture(6200).due==6160;
        assert t.pictureWait(6200)==Long.MAX_VALUE;
        t.reset(-500);
        send(t,20,0,7000);
        assert t.play(7010,(b,s,n)->{throw new AssertionError();})==490;
        assert t.picture(7020).due==7020;
        assert sound(t,7500)==960;
        t.reset(500);
        send(t,20,0,8000);
        t.put(new byte[8],0,-1,8380,0);
        assert t.picture(8380).data.length==8;
        assert t.picture(8600)==null;
        assert CastTiming.retryDelay(1,100)==120&&CastTiming.retryDelay(3,700)==480;
        assert CastTiming.retryDelay(4,800)<0&&CastTiming.retryDelay(1,3600)<0;
        envelopes();
        System.out.println("Cast timing, jitter, adjustments, stall and reset passed");
    }
}
