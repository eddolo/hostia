package local.hostia.tv;

// Integrate elapsed key-down time, independent of the remote's repeat interval.
final class SeekRamp {
    static final long HOLD=400;
    private static final int[] RATES={2,3,4,8,16,32,64};
    static int rate(long ms){return ms<HOLD?0:RATES[(int)Math.min(RATES.length-1,(ms-HOLD)/1000)];}
    static int position(int start,int duration,long elapsed,boolean forward){
        long left=Math.max(0,elapsed-HOLD),distance=10000;
        for(int rate:RATES){
            long step=rate==64?left:Math.min(left,1000);
            distance+=step*rate;left-=step;
        }
        return (int)Math.max(0,Math.min(duration-1L,start+(forward?distance:-distance)));
    }
}
