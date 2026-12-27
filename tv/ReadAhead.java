package local.hostia.tv;

import java.io.*;
import java.util.LinkedHashMap;
import javax.net.ssl.SSLException;

// One producer, aligned cache pages. Never hold the reader lock during network I/O.
final class ReadAhead {
    static final class InvalidRange extends IOException {
        final int status;
        InvalidRange(){this(0);}
        InvalidRange(int status){this.status=status;}
    }
    // Temporary gateway failures may be retried. Never accept an unexpected
    // response body, retry a rejected credential or follow a redirect.
    static void checkRange(int status,String range,long start,long end,long size)throws IOException{
        if(status==408||status==500||status==502||status==503||status==504)
            throw new IOException("Temporary stream interruption");
        if(status!=206||!("bytes "+start+"-"+(end-1)+"/"+size).equals(range))throw new InvalidRange(status);
    }
    private static final int[] BACKOFF={200,500,1200};
    interface Sink {void consume(DataInputStream in)throws IOException;}
    interface Source {void open(long start,long end,Sink sink)throws IOException;}
    static final int PAGE=256*1024, BATCH=8;
    private final LinkedHashMap<Long,byte[]> pages=new LinkedHashMap<>(32,.75f,true);
    private final Source source;
    private final int batch,capacity;
    private int ahead;
    private double bytesPerSecond;
    private long nextTuning;
    final long size;
    volatile boolean closed;
    private long cursor,waitingSince,demand=-1;
    private int retries;
    private boolean retrying;
    private double rateMbps;
    private IOException failure;
    private boolean started;
    ReadAhead(long length,Source src,boolean preview){
        size=length;source=src;
        // Keep room for the decoder and artwork even on smaller Fire TV heaps.
        capacity=preview?6:memoryPages(Runtime.getRuntime().maxMemory());
        batch=preview?1:BATCH;
        ahead=preview?1:Math.min(16,capacity-4);
    }
    static int memoryPages(long heap){
        return (int)Math.max(12,Math.min(64,heap/10/PAGE));
    }
    synchronized void tune(int durationMs){
        if(durationMs<=0||batch==1)return;
        bytesPerSecond=size*1000.0/durationMs;
        target(12);
    }
    private void target(int seconds){
        int pagesNeeded=(int)Math.ceil(bytesPerSecond*seconds/PAGE);
        ahead=Math.max(8,Math.min(capacity-4,pagesNeeded));
        notifyAll();
    }
    synchronized int window(){return ahead;}
    synchronized void delayed(){
        if(bytesPerSecond<=0)return;
        target(30);
        nextTuning=System.nanoTime()+60000000000L;
    }
    private synchronized void measured(long bytes,long nanos){
        if(nanos<=0||bytes<PAGE)return;
        double rate=bytes*1e9/nanos;
        rateMbps=rate*8/1e6;
        if(bytesPerSecond<=0)return;
        if(rate<bytesPerSecond*1.5)delayed();
        else if(nextTuning!=0&&System.nanoTime()-nextTuning>=0){
            target(12);nextTuning=0;
        }
    }
    synchronized boolean stop(){
        if(closed)return false;
        closed=true;pages.clear();notifyAll();return true;
    }
    synchronized boolean waiting(){
        return waitingSince!=0&&System.nanoTime()-waitingSince>350000000L;
    }
    synchronized boolean reconnecting(){return retrying&&demand>=0;}
    String stats(){
        long bytes=0;
        double rate;int attempts;
        synchronized(this){
            for(byte[] page:pages.values())bytes+=page.length;
            rate=rateMbps;attempts=retries;
        }
        return String.format(java.util.Locale.US,"Cache %.1f MiB",bytes/1048576.0)
            +(rate>0?String.format(java.util.Locale.US,"   ·   Last read %.1f Mb/s",rate):"")
            +"   ·   Retries "+attempts;
    }
    synchronized String problem(){
        if(failure instanceof InvalidRange){
            int status=((InvalidRange)failure).status;
            if(status==401||status==403)return "Playback access ended. Check sharing and sign in again.";
            if(status==404||status==410)return "Video unavailable. Refresh Cinema and open the title again.";
            if(status==429)return "The hub is busy. Wait a minute, then resume.";
            return "Video range unavailable. Refresh Cinema and check that the file hasn’t changed.";
        }
        if(failure instanceof SSLException)return "Secure connection failed. Verify the hub address and certificate.";
        return failure==null?null:"Connection interrupted. Check the network and hub, then resume.";
    }
    private void await(long page)throws IOException{
        if(failure!=null)throw failure;
        if(!started){started=true;new Thread(this::produce,"TV video buffer").start();}
        demand=page;
        notifyAll();
        try{wait();}catch(InterruptedException e){
            Thread.currentThread().interrupt();throw new InterruptedIOException();
        }finally{demand=-1;}
    }
    synchronized void warm()throws IOException{
        long target=Math.min(size,(long)Math.min(ahead,6)*PAGE);
        for(long i=0;i<target&&!closed;i+=PAGE){
            waitingSince=System.nanoTime();
            try{while(!closed&&!pages.containsKey(i))await(i);}
            finally{waitingSince=0;}
        }
    }
    // Serialize decoder calls separately so the worker can still publish pages.
    private final Object decoder=new Object();
    int read(long pos,byte[] dst,int offset,int count)throws IOException{
        if(count==0)return 0;
        if(pos<0||pos>=size)return -1;
        synchronized(decoder){
            int copied=0;
            // Android's MP4 extractor can treat a short sample read as end of stream.
            while(copied<count&&pos<size){
                synchronized(this){
                    cursor=pos-pos%PAGE;
                    notifyAll();
                    try{
                        while(!closed&&!pages.containsKey(cursor)){
                            if(waitingSince==0)waitingSince=System.nanoTime();
                            await(cursor);
                        }
                    }finally{
                        if(waiting())delayed();
                        waitingSince=0;
                    }
                    if(closed)return -1;
                    byte[] page=pages.get(cursor);
                    int delta=(int)(pos-cursor),n=Math.min(count-copied,page.length-delta);
                    System.arraycopy(page,delta,dst,offset+copied,n);
                    copied+=n;pos+=n;
                }
            }
            return copied;
        }
    }
    private synchronized long next()throws InterruptedException{
        while(!closed){
            for(long i=cursor;i<size&&i<cursor+(long)ahead*PAGE;i+=PAGE)
                if(!pages.containsKey(i))return i;
            wait();
        }
        return -1;
    }
    private synchronized long limit(long start){
        long end=start+PAGE;
        while(end<size&&end<start+(long)batch*PAGE&&!pages.containsKey(end))end+=PAGE;
        return Math.min(size,end);
    }
    private void fill(long start,long end,DataInputStream in)throws IOException{
        long before=System.nanoTime(),copied=0;
        for(long i=start;i<end&&!closed;i+=PAGE){
            byte[] bytes=new byte[(int)Math.min(PAGE,end-i)];
            in.readFully(bytes);
            synchronized(this){
                if(closed)return;
                if(pages.size()>=capacity){
                    java.util.Iterator<Long> keys=pages.keySet().iterator();
                    while(keys.hasNext()){
                        long old=keys.next();
                        if(old<cursor||old>=cursor+(long)ahead*PAGE){keys.remove();break;}
                    }
                }
                copied+=bytes.length;
                pages.put(i,bytes);retrying=false;notifyAll();
                if(!pages.containsKey(cursor)&&(cursor<start||cursor>=end))break;
            }
        }
        measured(copied,System.nanoTime()-before);
    }
    private boolean needed(long page){
        return page>=cursor&&page-cursor<(long)ahead*PAGE&&!pages.containsKey(page);
    }
    // Do not exhaust the retry budget for pages the viewer doesn't need yet.
    // A paused decoder may not ask for more bytes until long after Wi-Fi returns.
    private synchronized void retry(long start,int attempt,IOException error)throws IOException,InterruptedException{
        if(!needed(start)||closed)return;
        if(batch==1||attempt>=BACKOFF.length)throw error;
        while(!closed&&needed(start)&&(demand<0||pages.containsKey(demand)))wait();
        if(closed||!needed(start)||demand!=start)return;
        if(waitingSince!=0&&System.nanoTime()-waitingSince>=24000000000L)throw error;
        retrying=true;
        long until=System.nanoTime()+BACKOFF[attempt]*1000000L;
        for(long remaining;!closed&&needed(start)&&(remaining=until-System.nanoTime())>0;)
            wait(remaining/1000000L,(int)(remaining%1000000L));
        if(!closed&&needed(start))retries++;
    }
    private void produce(){
        try{
            int failures=0;
            long last=-1;
            while(!closed){
                long start=next();
                if(start<0)return;
                if(start!=last){last=start;failures=0;}
                long end=limit(start);
                try{
                    source.open(start,end,in->fill(start,end,in));
                    synchronized(this){if(!closed&&needed(start))throw new EOFException();}
                    failures=0;
                }catch(IOException e){
                    if(closed)return;
                    // A truncated HTTP body can be a ProtocolException on Fire OS.
                    // Resume at the first missing page, but never retry a rejected range or TLS failure.
                    if(e instanceof InvalidRange||e instanceof SSLException)throw e;
                    retry(start,failures++,e);
                }
            }
        }catch(Exception e){
            synchronized(this){
                retrying=false;
                failure=e instanceof IOException?(IOException)e:new IOException("Video read failed",e);
                notifyAll();
            }
        }
    }
}
