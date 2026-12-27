package local.hostia.tv;
public class SeekRampTest {
    public static void main(String[] args) {
        int duration=7200000;
        assert SeekRamp.position(30000,duration,120,true)==40000;
        assert SeekRamp.position(30000,duration,300,false)==20000;
        assert SeekRamp.position(500,duration,300,false)==0;
        assert SeekRamp.position(duration-500,duration,300,true)==duration-1;
        assert SeekRamp.position(0,duration,3400,true)==19000;
        int last=0;
        for(int i=0;i<120000;i+=10){
            int pos=SeekRamp.position(0,duration,i,true);
            assert pos>=last && pos<duration;
            assert SeekRamp.position(duration-1,duration,i,false)==duration-1-pos;
            last=pos;
        }
        assert SeekRamp.rate(399)==0 && SeekRamp.rate(400)==2 && SeekRamp.rate(1400)==3;
        assert SeekRamp.rate(2400)==4 && SeekRamp.rate(6400)==64;
        assert SeekRamp.jump(0,duration,0,true)==72000;
        assert SeekRamp.jump(duration-1,duration,0,false)==duration-1-72000;
        assert SeekRamp.jump(500,90000,0,true)==1500;
        assert SeekRamp.jump(10,duration,12000,true)==duration-1;
        assert SeekRamp.jump(duration-1,duration,12000,false)==0;
        assert SeekRamp.jump(0,Integer.MAX_VALUE,Long.MAX_VALUE,true)==Integer.MAX_VALUE-1;
        assert SeekRamp.position(0,0,100,true)==0;
        assert SeekRamp.position(1000,duration,Long.MAX_VALUE,true)==duration-1;
        SeekRamp.Pending seek=new SeekRamp.Pending();
        assert seek.request(12000,duration)==12000;
        assert seek.request(21000,duration)==-1;
        assert seek.request(31000,duration)==-1;
        assert seek.busy() && seek.target()==31000;
        assert seek.complete()==31000;
        assert seek.request(31000,duration)==-1;
        assert seek.complete()==-1 && !seek.busy();
        assert seek.complete()==-1;
        assert seek.request(-200,duration)==0;
        assert seek.request(duration,duration)==-1;
        assert seek.complete()==duration-1;
        assert seek.complete()==-1;
        System.out.println("Scan, full-title jumps, clamping and coalesced seek completion passed");
    }
}
