package local.hostia.tv;

import java.util.ArrayDeque;
import java.util.Arrays;

// Keep JPEGs compressed until they are due. Never queue decoded TV bitmaps.
final class CastTiming {
    // HTA1 / HTP1 wrap audio and an image. HTB1 is the private TV browser.
    static final class Packet {
        final boolean browser,pointer;
        final int offset,pcm;
        Packet(byte[] data){
            if(data.length<4)throw new IllegalArgumentException();
            java.nio.ByteBuffer header=java.nio.ByteBuffer.wrap(data);
            int kind=header.getInt();
            browser=kind==0x48544231;
            if(data.length>(browser?1048576+4:524288+24008))throw new IllegalArgumentException();
            pointer=kind==0x48545031;
            if(pointer||kind==0x48544131){
                if(data.length<8)throw new IllegalArgumentException();
                pcm=header.getInt();
                if(pcm<0||pcm>24000||(pcm&1)!=0)throw new IllegalArgumentException();
                offset=8+pcm;
            }else{pcm=-1;offset=browser?4:0;}
            if(offset+3>data.length||data[offset]!=(byte)255||data[offset+1]!=(byte)216||
                    data[offset+2]!=(byte)255)throw new IllegalArgumentException();
        }
    }
    static final class Frame {
        final byte[] data;
        final int offset;
        final long due;
        Frame(byte[] data,int offset,long due){this.data=data;this.offset=offset;this.due=due;}
    }
    private final ArrayDeque<Frame> video=new ArrayDeque<>(),audio=new ArrayDeque<>();
    private int bytes,adjust,audioOffset;
    private long lastAudio=-10000;
    void reset(int correction){
        video.clear();audio.clear();bytes=0;audioOffset=0;lastAudio=-10000;
        adjust=Math.max(-500,Math.min(500,correction));
    }
    void put(byte[] data,int offset,int pcm,long now,int queuedMs){
        if(pcm>0){
            // Audio ends at the latest picture. Drop old samples after a stall.
            int n=Math.min(pcm,6144);
            byte[] chunk=Arrays.copyOfRange(data,8+pcm-n,8+pcm);
            audio.add(new Frame(chunk,0,now+Math.max(0,-adjust)));
            while(audio.size()>40){audio.remove();audioOffset=0;}
            lastAudio=now;
        }
        if(data.length==0)return;
        // Count the hardware queue and the unwritten tails of pending chunks
        // once. Keep sub-millisecond fractions until the final conversion.
        long due=now;
        if(now-lastAudio<350){
            discardLate(now);
            long tail=Math.max(0,queuedMs)*48L;
            int written=audioOffset;
            for(Frame f:audio){
                tail=Math.max(tail,(f.due-now)*48)+f.data.length-written;
                written=0;
            }
            due+=Math.max(0,Math.min(180+Math.max(0,adjust),tail/48+adjust));
        }
        // A newer picture can be due sooner after audio drains or disappears.
        while(!video.isEmpty()&&video.peekLast().due>=due)bytes-=video.removeLast().data.length;
        video.add(new Frame(data,offset,due));bytes+=data.length;
        while(video.size()>1&&(bytes>6291456||video.size()>50))bytes-=video.remove().data.length;
    }
    Frame picture(long now){
        Frame ready=null;
        while(!video.isEmpty()&&video.peek().due<=now){
            ready=video.remove();bytes-=ready.data.length;
        }
        return ready;
    }
    private void discardLate(long now){
        while(!audio.isEmpty()&&audio.peek().due<now-130){audio.remove();audioOffset=0;}
    }
    interface Sink { int write(byte[] samples,int offset,int count); }
    // Return the next wake-up delay. A short write or zero is backpressure,
    // not permission to throw away the rest of the packet.
    long play(long now,Sink sink){
        discardLate(now);
        while(!audio.isEmpty()){
            Frame f=audio.peek();
            if(f.due>now)return f.due-now;
            int count=f.data.length-audioOffset;
            int n=sink.write(f.data,audioOffset,count);
            if(n>=0&&n<count&&(n&1)==0){audioOffset+=n;return 5;}
            audio.remove();audioOffset=0;
        }
        return Long.MAX_VALUE;
    }
    long pictureWait(long now){
        return video.isEmpty()?Long.MAX_VALUE:Math.max(0,video.peek().due-now);
    }
    // A short network interruption can recover inside the existing room.
    // Never create a fresh room or replay a command as part of a retry.
    static int retryDelay(int failures,long sinceReply){
        if(failures<1||failures>3||sinceReply<0||sinceReply>3500)return -1;
        return 120<<(failures-1);
    }
}
