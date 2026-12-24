package local.hostia.tv;

import java.io.*;
import java.util.LinkedHashMap;
import javax.net.ssl.SSLException;

// One producer, aligned cache pages. Never hold the reader lock during network I/O.
final class ReadAhead {
    static final class InvalidRange extends IOException {}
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
    private long cursor,waitingSince;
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
        if(bytesPerSecond<=0||nanos<=0||bytes<PAGE)return;
        double rate=bytes*1e9/nanos;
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
    private void await()throws IOException{
        if(failure!=null)throw failure;
        if(!started){started=true;new Thread(this::produce,"TV video buffer").start();}
        try{wait();}catch(InterruptedException e){
            Thread.currentThread().interrupt();throw new InterruptedIOException();
        }
    }
    synchronized void warm()throws IOException{
        long target=Math.min(size,6L*PAGE);
        for(long i=0;i<target&&!closed;i+=PAGE)while(!closed&&!pages.containsKey(i))await();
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
                            await();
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
                pages.put(i,bytes);notifyAll();
                if(!pages.containsKey(cursor)&&(cursor<start||cursor>=end))return;
            }
        }
    }
    private void produce(){
        try{
            int failures=0;
            while(!closed){
                long start=next();
                if(start<0)return;
                long end=limit(start);
                try{
                    long before=System.nanoTime();
                    source.open(start,end,in->fill(start,end,in));
                    measured(end-start,System.nanoTime()-before);
                    failures=0;
                }catch(IOException e){
                    if(closed)return;
                    // A truncated HTTP body can be a ProtocolException on Fire OS.
                    // Resume at the first missing page, but never retry a rejected range or TLS failure.
                    if(e instanceof InvalidRange||e instanceof SSLException)throw e;
                    synchronized(this){
                        if(pages.containsKey(start))failures=0;
                        else if(++failures>1)throw e;
                    }
                }
            }
        }catch(Exception e){
            synchronized(this){failure=new IOException("Video read failed",e);notifyAll();}
        }
    }
}
