package local.hostia.tv;

// Integrate elapsed key-down time, independent of the remote's repeat interval.
final class SeekRamp {
    static final long HOLD=400;
    private static final int[] RATES={2,3,4,8,16,32,64};
    static int rate(long ms){return ms<HOLD?0:RATES[(int)Math.min(RATES.length-1,(ms-HOLD)/1000)];}
    static int position(int start,int duration,long elapsed,boolean forward){
        if(duration<=0)return 0;
        long left=Math.max(0,Math.min(Integer.MAX_VALUE,elapsed)-HOLD),distance=10000;
        for(int rate:RATES){
            long step=rate==64?left:Math.min(left,1000);
            distance+=step*rate;left-=step;
        }
        return (int)Math.max(0,Math.min(duration-1L,start+(forward?distance:-distance)));
    }
    // A separate full-title preview uses 1% steps. Keep arithmetic wide for
    // multi-hour videos. Holding a direction crosses the whole title in ~10s.
    static int jump(int start,int duration,long elapsed,boolean forward){
        if(duration<=0)return 0;
        long steps=1+Math.max(0,Math.min(12000,elapsed)-HOLD)/100;
        long distance=steps*Math.max(1000,(duration+99L)/100);
        return (int)Math.max(0,Math.min(duration-1L,start+(forward?distance:-distance)));
    }
    // Android's seek-complete callback has no request ID. Serialize seeks and
    // keep only the most recent target when a user taps rapidly.
    static final class Pending {
        private int active=-1,latest;
        boolean busy(){return active>=0;}
        int target(){return latest;}
        int request(int ms,int duration){
            latest=Math.max(0,Math.min(duration-1,ms));
            if(busy())return -1;
            return active=latest;
        }
        int complete(){
            if(!busy())return -1;
            return active=active==latest?-1:latest;
        }
    }
}
