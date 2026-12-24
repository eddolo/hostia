package local.hostia.tv;

import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

// javac -d <out> tv/ReadAhead.java tests/ReadAheadTest.java
// java -cp <out> local.hostia.tv.ReadAheadTest
public final class ReadAheadTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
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
    }
}
