package local.hostia.tv;
public final class CastControlsTest {
    public static void main(String[] args){
        assert CastControls.read(null)==CastControls.LEGACY;
        assert CastControls.read(null).enabled;
        assert CastControls.frameStatus(null,false)==CastControls.LEGACY;
        assert !CastControls.frameStatus(null,true).enabled;
        assert CastControls.frameStatus("pointer",true)==CastControls.POINTER;
        assert CastControls.read("pointer")==CastControls.POINTER;
        assert CastControls.read("connected")==CastControls.CONNECTED;
        assert CastControls.read("pointer").enabled && CastControls.read("connected").enabled;
        for(String blocked:new String[]{"off","waiting","expired","disconnected","invalid",""})
            assert !CastControls.read(blocked).enabled;
        assert CastControls.read("expired")!=CastControls.read("waiting");
        CastControls.Cursor pointer=new CastControls.Cursor();
        assert "move".equals(pointer.move(1,0,0,100))&&pointer.x==648;
        assert pointer.move(1,0,1,115)==null&&pointer.x==648;
        assert "move".equals(pointer.move(1,0,1,160))&&pointer.x==668;
        assert "move".equals(pointer.move(1,0,11,220))&&pointer.x==710;
        pointer.y=715;
        assert "move".equals(pointer.move(0,1,11,300))&&pointer.y==719;
        assert "down".equals(pointer.move(0,1,12,360));
        assert pointer.move(0,1,13,420)==null;
        assert "down".equals(pointer.move(0,1,16,600));
        pointer.y=0;
        assert "up".equals(pointer.move(0,-1,0,640));
        pointer.centre();assert pointer.x==640&&pointer.y==360;
        long[] time={10};
        java.util.ArrayDeque<Runnable> work=new java.util.ArrayDeque<>();
        CastControls.Commands queue=new CastControls.Commands(work::add,()->time[0]);
        StringBuilder delivered=new StringBuilder();
        for(int i=0;i<50;i++){
            final int n=i;
            assert queue.submit(true,()->delivered.append(n));
        }
        assert queue.submit(false,()->delivered.append("click"));
        assert queue.submit(true,()->delivered.append("move"));
        assert queue.submit(false,()->delivered.append("scroll"));
        assert work.size()==1;
        work.remove().run();
        assert delivered.toString().equals("49clickmovescroll");
        for(int i=0;i<6;i++)assert queue.submit(false,()->delivered.append("stale"));
        assert !queue.submit(false,()->delivered.append("overload"));
        time[0]+=701;
        work.remove().run();
        assert queue.submit(false,()->delivered.append("old"));
        queue.suspend(true);
        assert !queue.submit(false,()->delivered.append("offline"));
        queue.suspend(false);
        assert queue.submit(false,()->delivered.append("new"));
        work.remove().run();
        assert delivered.toString().equals("49clickmovescrollnew");
        assert queue.submit(false,()->delivered.append("revoked"));
        queue.close();
        queue.suspend(false);
        assert !queue.submit(false,()->delivered.append("closed"));
        work.remove().run();
        assert delivered.toString().equals("49clickmovescrollnew");
        System.out.println("Cast state, pointer, scrolling, bounded input order and stale command removal passed");
    }
}
