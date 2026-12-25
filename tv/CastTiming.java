package local.hostia.tv;

import java.util.ArrayDeque;
import java.util.Arrays;

// Keep JPEGs compressed until they are due. Never queue decoded TV bitmaps.
final class CastTiming {
    static final class Frame {
        final byte[] data;
        final int offset;
        final long due;
        Frame(byte[] data,int offset,long due){this.data=data;this.offset=offset;this.due=due;}
    }
    private final ArrayDeque<Frame> video=new ArrayDeque<>(),audio=new ArrayDeque<>();
    private int bytes,adjust;
    private long lastAudio=-10000;
    private int lead;
    void reset(int correction){
        video.clear();audio.clear();bytes=0;lead=0;lastAudio=-10000;
        adjust=Math.max(-500,Math.min(500,correction));
    }
    void put(byte[] data,int offset,int pcm,long now,int queuedMs){
        if(pcm>0){
            // Audio ends at the latest picture. Drop old samples after a stall.
            int n=Math.min(pcm,6144);
            byte[] chunk=Arrays.copyOfRange(data,8+pcm-n,8+pcm);
            audio.add(new Frame(chunk,0,now+Math.max(0,-adjust)));
            while(audio.size()>40)audio.remove();
            int target=Math.min(180,queuedMs+n/48);
            lead=now-lastAudio>350?target:(lead*3+target)/4;
            lastAudio=now;
        }
        if(data.length==0)return;
        int delay=now-lastAudio<350?Math.max(0,lead+Math.max(0,adjust)):0;
        video.add(new Frame(data,offset,now+delay));bytes+=data.length;
        while(video.size()>1&&(bytes>6291456||video.size()>50))bytes-=video.remove().data.length;
    }
    Frame picture(long now){
        Frame ready=null;
        while(!video.isEmpty()&&video.peek().due<=now){
            ready=video.remove();bytes-=ready.data.length;
        }
        return ready;
    }
    byte[] sound(long now){
        while(!audio.isEmpty()&&audio.peek().due<now-130)audio.remove();
        return !audio.isEmpty()&&audio.peek().due<=now?audio.remove().data:null;
    }
}
