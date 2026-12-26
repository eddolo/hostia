package local.hostia.tv;
public final class CastTimingTest {
    // 24 kHz, mono, 16-bit. The final byte stands in for a JPEG.
    static byte[] packet(int ms) { return new byte[8+48*ms+1]; }
    static void send(CastTiming clock,int ms,int queued,long now) {
        clock.put(packet(ms),8+48*ms,48*ms,now,queued);
    }
    public static void main(String[] args) {
        CastTiming t=new CastTiming();
        t.reset(0);
        send(t,100,0,0);
        assert t.sound(0).length==4800;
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
        assert t.sound(1000)!=null && t.picture(1089)==null;
        assert t.picture(1090)!=null;
        t.reset(-50);
        send(t,40,0,2000);
        assert t.picture(2040)!=null && t.sound(2049)==null;
        assert t.sound(2050)!=null;
        t.reset(0);
        send(t,500,0,3000);
        assert t.sound(3000).length==6144;
        assert t.picture(3128)!=null;
        send(t,10,0,3200);
        assert t.sound(3400)==null;
        t.put(new byte[7],0,-1,3700,0);
        assert t.picture(3700).data.length==7;
        t.reset(500);
        send(t,20,0,4000);
        t.reset(0);
        assert t.sound(4500)==null && t.picture(4600)==null;
        System.out.println("Cast timing, jitter, adjustments, stall and reset passed");
    }
}
