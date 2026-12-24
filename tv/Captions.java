package local.hostia.tv;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;

final class Captions {
    static final int MAX=1048576;
    static final class Track {
        final String name,path;
        Track(String name,String path){this.name=name;this.path=path;}
    }
    private static final Pattern TIME=Pattern.compile("(?:(\\d{1,3}):)?([0-5]\\d):([0-5]\\d)[.,](\\d{3})");
    private static final Pattern TAG=Pattern.compile("<[^<>\\n]*>");
    private static long ms(String value){
        Matcher m=TIME.matcher(value);
        if(!m.matches())return -1;
        return (m.group(1)==null?0L:Long.parseLong(m.group(1))*3600000L)
            +Long.parseLong(m.group(2))*60000+Long.parseLong(m.group(3))*1000+Long.parseLong(m.group(4));
    }
    private static final class Cue {
        long start,end;
        String text;
    }
    private final ArrayList<Cue> list=new ArrayList<>();
    Captions(byte[] raw)throws IOException{
        if(raw.length>MAX)throw new IOException();
        String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString()
            .replace("\r\n","\n").replace('\r','\n').replace("\ufeff","");
        for(String block:text.split("\n[ \\t]*\n")){
            if(block.length()>4608)continue;
            String[] lines=block.trim().split("\n",3);
            int i=lines[0].contains("-->")?0:1;
            if(lines.length<=i+1)continue;
            String[] timing=lines[i].trim().split("\\s+",4);
            if(timing.length<3||!timing[1].equals("-->"))continue;
            Cue cue=new Cue();
            cue.start=ms(timing[0]);cue.end=ms(timing[2]);
            if(cue.start<0||cue.end<=cue.start)continue;
            String value=lines[i+1]+(i==0&&lines.length==3?"\n"+lines[2]:"");
            cue.text=TAG.matcher(value).replaceAll("").trim();
            if(cue.text.isEmpty()||cue.text.length()>4096)continue;
            list.add(cue);
            if(list.size()>10000)throw new IOException();
        }
        if(list.isEmpty())throw new IOException();
        list.sort(Comparator.comparingLong(c->c.start));
    }
    String at(int time){
        int l=0,r=list.size();
        while(l<r){
            int mid=(l+r)>>>1;
            if(list.get(mid).start<=time)l=mid+1;else r=mid;
        }
        if(l==0)return "";
        Cue cue=list.get(l-1);
        return time<cue.end?cue.text:"";
    }
    // Separate platform HTTPS connection. Never reuse hub headers, cookies or TLS settings.
    static byte[] download(String url)throws IOException{
        URL u=new URL(url.trim());
        if(!"https".equals(u.getProtocol())||u.getUserInfo()!=null||u.getHost().isEmpty()
                ||(u.getPort()!=-1&&u.getPort()!=443))throw new IOException();
        HttpsURLConnection c=(HttpsURLConnection)u.openConnection();
        try{
            c.setUseCaches(false);c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(5000);c.setReadTimeout(5000);
            c.setRequestProperty("Accept-Encoding","identity");
            long begin=System.nanoTime();
            if(c.getResponseCode()!=200||c.getContentLength()>MAX)throw new IOException();
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[8192];
                int n;
                while((n=in.read(b))!=-1){
                    if(out.size()+n>MAX||System.nanoTime()-begin>15000000000L)throw new IOException();
                    out.write(b,0,n);
                }
                return out.toByteArray();
            }
        }finally{c.disconnect();}
    }
}
