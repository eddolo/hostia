package local.hostia.tv;

import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.*;

// javac -d <out> tv/ReadAhead.java tests/ReadAheadTest.java
// java -cp <out> local.hostia.tv.ReadAheadTest
public final class ReadAheadTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    private static void ranges()throws Exception{
        ReadAhead.checkRange(206,"bytes 0-4/10",0,5,10);
        for(int status:new int[]{200,206,301,401,403,404,416,429}){
            try{ReadAhead.checkRange(status,"bytes 0-5/10",0,5,10);throw new AssertionError();}
            catch(ReadAhead.InvalidRange e){check(e.status==status);}
        }
        for(IOException problem:new IOException[]{new ReadAhead.InvalidRange(403),new javax.net.ssl.SSLException("private detail")}){
            AtomicInteger calls=new AtomicInteger();
            ReadAhead stream=new ReadAhead(20,(a,b,sink)->{calls.incrementAndGet();throw problem;},false);
            try{
                try{stream.warm();throw new AssertionError();}
                catch(IOException expected){check(calls.get()==1);}
                check(stream.problem()!=null&&!stream.problem().contains("private detail"));
            }finally{stream.stop();}
        }
    }
    private static void interruptions(byte[] source)throws Exception{
        int page=ReadAhead.PAGE;
        AtomicInteger calls=new AtomicInteger();
        ReadAhead stream=new ReadAhead(page*5,(a,b,sink)->{
            int attempt=calls.incrementAndGet();
            if(attempt==1)ReadAhead.checkRange(503,null,a,b,page*5);
            if(attempt==2)throw new java.net.SocketTimeoutException();
            if(attempt==4)check(a==page);
            int length=attempt==3?page+117:(int)(b-a);
            sink.consume(new DataInputStream(new ByteArrayInputStream(source,(int)a,length)));
        },false);
        try{
            stream.warm();
            byte[] result=new byte[page*5];
            check(stream.read(0,result,0,result.length)==result.length);
            check(Arrays.equals(result,0,result.length,source,0,result.length));
            check(calls.get()==4&&!stream.reconnecting()&&stream.problem()==null);
            check(stream.stats().contains("Retries 2"));
        }finally{stream.stop();}
        // A speculative range can fail while a viewer is paused. It should
        // sleep until the decoder needs a new page, then recover in place.
        CountDownLatch failed=new CountDownLatch(1);
        calls.set(0);
        ReadAhead paused=new ReadAhead(page*11,(a,b,sink)->{
            if(calls.incrementAndGet()==2){failed.countDown();throw new EOFException();}
            sink.consume(new DataInputStream(new ByteArrayInputStream(source,(int)a,(int)(b-a))));
        },false);
        try{
            paused.warm();
            check(paused.read(7L*page,new byte[1],0,1)==1);
            check(failed.await(3,TimeUnit.SECONDS));
            Thread.sleep(400);
            check(calls.get()==2&&paused.problem()==null);
            byte[] result=new byte[500];
            check(paused.read(8L*page,result,0,500)==500);
            check(Arrays.equals(result,0,500,source,8*page,8*page+500));
        }finally{paused.stop();}
        // Closing during retry wakes the blocked read and cancels backoff.
        CountDownLatch outage=new CountDownLatch(1);
        ReadAhead blocked=new ReadAhead(page,(a,b,sink)->{outage.countDown();throw new EOFException();},false);
        FutureTask<Integer> read=new FutureTask<>(()->blocked.read(0,new byte[10],0,10));
        new Thread(read).start();
        try{check(outage.await(3,TimeUnit.SECONDS));}
        finally{blocked.stop();}
        check(read.get(1,TimeUnit.SECONDS)==-1);
        calls.set(0);
        ReadAhead offline=new ReadAhead(page,(a,b,sink)->{calls.incrementAndGet();throw new EOFException();},false);
        try{
            try{offline.warm();throw new AssertionError();}
            catch(IOException expected){check(calls.get()==4&&offline.problem()!=null);}
        }finally{offline.stop();}
    }
    public static void main(String[] args)throws Exception{
        int page=ReadAhead.PAGE;
        check(ReadAhead.memoryPages(32L*1024*1024)==12);
        check(ReadAhead.memoryPages(512L*1024*1024)==64);
        ReadAhead adaptive=new ReadAhead(page*120L,(a,b,sink)->{},false);
        adaptive.tune(120000);int steady=adaptive.window();
        adaptive.delayed();check(adaptive.window()>=steady&&adaptive.window()<=60);
        adaptive.tune(3000);check(adaptive.window()<=60);
        adaptive.tune(3600000);check(adaptive.window()==8);
        adaptive.stop();
        byte[] source=new byte[page*73+111];
        new Random(13).nextBytes(source);
        AtomicInteger requests=new AtomicInteger();
        ReadAhead stream=new ReadAhead(source.length,(a,b,sink)->{
            if(requests.getAndIncrement()==0)throw new java.net.ProtocolException("unexpected end of stream");
            sink.consume(new DataInputStream(new ByteArrayInputStream(source,(int)a,(int)(b-a))));
        },false);
        try{
            stream.warm();
            byte[] dst=new byte[page+333];
            for(int pos:new int[]{source.length-20,0,page-2,2*page-300,31*page,70*page,5*page,0}){
                int n=stream.read(pos,dst,7,dst.length-7);
                check(n==Math.min(dst.length-7,source.length-pos));
                check(Arrays.equals(dst,7,7+n,source,pos,pos+n));
            }
            int start=requests.get();
            for(int i=0;i<source.length;i+=61421){
                int n=stream.read(i,dst,0,61421);
                check(n==Math.min(61421,source.length-i));
                check(Arrays.equals(dst,0,n,source,i,i+n));
            }
            check(requests.get()-start<20);
            check(stream.read(source.length,dst,0,1)==-1);
            System.out.println("Exact cross-page, retry, tail index, seeks, EOF and full scan passed");
        }finally{stream.stop();}
        check(stream.read(0,new byte[1],0,1)==-1);
        ranges();interruptions(source);
        System.out.println("Bounded retries, partial ranges, pause recovery, cancellation and TLS/access rejection passed");
    }
}
