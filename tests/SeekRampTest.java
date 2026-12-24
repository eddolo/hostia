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
    }
}
