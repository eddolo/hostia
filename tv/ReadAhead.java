package local.hostia.tv;

import java.io.*;
import java.util.LinkedHashMap;
import javax.net.ssl.SSLException;

// One producer, aligned cache pages. Never hold the reader lock during network I/O.
final class ReadAhead {
    static final class InvalidRange extends IOException {}
    interface Sink {void consume(DataInputStream in)throws IOException;}
    interface Source {void open(long start,long end,Sink sink)throws IOException;}
    static final int PAGE=256*1024, CAPACITY=32, AHEAD=16, BATCH=8;
    private final LinkedHashMap<Long,byte[]> pages=new LinkedHashMap<>(32,.75f,true);
    private final Source source;
    private final int ahead,batch,capacity;
    final long size;
    volatile boolean closed;
    private long cursor,waitingSince;
    private IOException failure;
    private boolean started;
    ReadAhead(long length,Source src,boolean preview){
        size=length;source=src;
        ahead=preview?1:AHEAD;batch=preview?1:BATCH;capacity=preview?6:CAPACITY;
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
                    }finally{waitingSince=0;}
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
                    source.open(start,end,in->fill(start,end,in));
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
