package local.hostia.tv;

// Null status means the sender predates status headers.
enum CastControls {
    LEGACY("Hostia Cast",true),
    OFF("Enable playback controls on the PC",false),
    WAITING("Connect Cast Remote on the shared tab",false),
    EXPIRED("Connection expired. Enable controls again on the PC",false),
    DISCONNECTED("Remote disconnected. Reconnect Cast Remote on the PC",false),
    CONNECTED("Playback controls connected",true),
    POINTER("Pointer connected",true);

    final String message;
    final boolean enabled;
    CastControls(String message,boolean enabled){this.message=message;this.enabled=enabled;}
    static CastControls read(String status){
        if(status==null)return LEGACY;
        switch(status){
        case "connected":return CONNECTED;
        case "pointer":return POINTER;
        case "waiting":return WAITING;
        case "expired":return EXPIRED;
        case "off":return OFF;
        default:return DISCONNECTED;
        }
    }
    static CastControls frameStatus(String status,boolean alreadyReported){
        // Missing status can only mean legacy on a sender that has never
        // reported a status, even after recovering the video connection.
        return status==null&&alreadyReported?DISCONNECTED:read(status);
    }

    // The private browser and the mirrored page use the same normalized
    // coordinates, edge scroll and hold acceleration.
    static final class Cursor {
        int x=640,y=360;
        private long lastMove=-1000,lastScroll=-1000;
        void centre(){x=640;y=360;lastMove=lastScroll=-1000;}
        boolean scroll(int repeat,long time){
            if(repeat>0&&time-lastScroll<240)return false;
            lastScroll=time;
            return true;
        }
        String move(int dx,int dy,int repeat,long time){
            if(repeat>0&&time-lastMove<40)return null;
            lastMove=time;
            if((dy<0&&y==0)||(dy>0&&y==719))
                return scroll(repeat,time)?(dy<0?"up":"down"):null;
            int step=repeat>9?42:repeat>0?20:8;
            int nextX=Math.min(1279,Math.max(0,x+dx*step));
            int nextY=Math.min(719,Math.max(0,y+dy*step));
            if(nextX==x&&nextY==y)return null;
            x=nextX;y=nextY;
            return "move";
        }
    }

    // Coalesce movement without overtaking clicks. Keep at most one worker
    // scheduled and discard stale input after a stalled request or disconnect.
    static final class Commands {
        private static final class Entry {
            final long time;
            final boolean move;
            final Runnable action;
            Entry(long time,boolean move,Runnable action){this.time=time;this.move=move;this.action=action;}
        }
        private final java.util.ArrayDeque<Entry> queue=new java.util.ArrayDeque<>();
        private final java.util.concurrent.Executor executor;
        private final java.util.function.LongSupplier clock;
        private boolean running,closed,suspended;
        Commands(java.util.concurrent.Executor executor,java.util.function.LongSupplier clock){
            this.executor=executor;this.clock=clock;
        }
        synchronized void close(){closed=true;queue.clear();}
        synchronized void suspend(boolean value){suspended=value;if(value)queue.clear();}
        synchronized boolean submit(boolean movement,Runnable action){
            if(closed||suspended)return false;
            if(movement&&!queue.isEmpty()&&queue.peekLast().move)queue.removeLast();
            if(queue.size()>=6)return false;
            queue.add(new Entry(clock.getAsLong(),movement,action));
            if(!running){
                running=true;
                executor.execute(this::drain);
            }
            return true;
        }
        private void drain(){
            for(;;){
                Entry entry;
                synchronized(this){
                    entry=queue.poll();
                    if(entry==null){running=false;return;}
                }
                if(clock.getAsLong()-entry.time<700)entry.action.run();
            }
        }
    }
}
