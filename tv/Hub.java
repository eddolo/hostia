package local.hostia.tv;

import android.media.MediaDataSource;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.*;
import javax.net.ssl.*;
import org.json.*;

final class Hub {
    final String origin;
    final SSLSocketFactory tls;
    final String fingerprint;
    volatile String token="", cookie="";
    static String address(String raw) throws IOException {
        String s=raw.trim();
        if(!s.startsWith("https://")) s="https://"+s;
        if(!s.matches("https://(?:[0-9.]+|\\[[0-9a-fA-F:]+\\]):4783[24]/?"))
            throw new Rejected("Enter the IP address and port 47832 or 47834. Leave out any invitation code.");
        URL u=new URL(s);
        String host=u.getHost();
        if(!host.contains(":") && !host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) throw new Rejected("Check the IP address.");
        InetAddress ip=InetAddress.getByName(host);
        if(ip.isAnyLocalAddress()||ip.isMulticastAddress()) throw new Rejected("Check the IP address.");
        return "https://"+u.getAuthority();
    }
    // The first handshake deliberately fails. No HTTP or credentials until explicit approval.
    static final class Probe implements X509TrustManager {
        X509Certificate leaf;
        public void checkServerTrusted(X509Certificate[] chain,String auth)throws CertificateException{
            if(chain.length>0)leaf=chain[0];
            throw new CertificateException("Fingerprint only");
        }
        public void checkClientTrusted(X509Certificate[] c,String a)throws CertificateException{throw new CertificateException();}
        public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
    }
    Hub(String input)throws Exception {
        origin=address(input);
        Probe probe=new Probe();
        SSLContext preview=SSLContext.getInstance("TLS");
        preview.init(null,new TrustManager[]{probe},null);
        HttpsURLConnection c=(HttpsURLConnection)new URL(origin+"/api/status").openConnection();
        c.setSSLSocketFactory(preview.getSocketFactory());
        c.setConnectTimeout(6000); c.setReadTimeout(6000); c.setInstanceFollowRedirects(false);
        try{c.connect();}catch(IOException e){if(probe.leaf==null)throw e;}finally{c.disconnect();}
        X509Certificate cert=probe.leaf;
        cert.checkValidity();
        cert.verify(cert.getPublicKey());
        StringBuilder hex=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(cert.getEncoded())){
            if(hex.length()>0)hex.append(':');
            hex.append(String.format(Locale.US,"%02X",b&255));
        }
        fingerprint=hex.toString();
        KeyStore store=KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null,null);store.setCertificateEntry("hub",cert);
        TrustManagerFactory factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        SSLContext context=SSLContext.getInstance("TLS");
        context.init(null,factory.getTrustManagers(),null);
        tls=context.getSocketFactory();
    }
    HttpsURLConnection connection(String path)throws IOException{
        HttpsURLConnection c=(HttpsURLConnection)new URL(origin+"/api/"+path).openConnection();
        c.setSSLSocketFactory(tls);c.setInstanceFollowRedirects(false);c.setUseCaches(false);
        c.setConnectTimeout(7000);c.setReadTimeout(12000);
        c.setRequestProperty("Origin",origin);
        c.setRequestProperty("Accept-Encoding","identity");
        if(!token.isEmpty())c.setRequestProperty("Authorization","Bearer "+token);
        if(!cookie.isEmpty())c.setRequestProperty("Cookie",cookie);
        return c;
    }
    static final class Rejected extends IOException {
        Rejected(String message){super(message);}
    }
    byte[] fetch(String path,JSONObject body)throws IOException{
        HttpsURLConnection c=connection(path);
        try{
            if(body!=null){
                c.setRequestMethod("POST");c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json");
                try(OutputStream out=c.getOutputStream()){out.write(body.toString().getBytes("UTF-8"));}
            }
            int status=c.getResponseCode();
            if(status==204)return new byte[0];
            if(status!=200){
                if(status==429)throw new Rejected("Too many attempts. Wait a minute.");
                if(path.equals("login"))throw new Rejected("Sign-in failed. Check the account, password, pairing code and authenticator.");
                throw new Rejected("Access unavailable. Refresh Cinema or sign in again.");
            }
            if(path.equals("login")){
                String value=c.getHeaderField("Set-Cookie");
                if(value!=null&&value.split(";")[0].matches("__Host-hostia-[0-9a-f]{24}=[0-9a-f]{64}"))cookie=value.split(";")[0];
            }
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buf=new byte[16384]; int n;
                while((n=in.read(buf))!=-1){
                    if(out.size()+n>(path.startsWith("cinema/cover/")?262144:8388608))throw new Rejected("Response too large.");
                    out.write(buf,0,n);
                }
                return out.toByteArray();
            }
        }finally{c.disconnect();}
    }
    String api(String path,JSONObject data)throws IOException{return new String(fetch(path,data),"UTF-8");}
    JSONObject get(String path)throws Exception{return new JSONObject(api(path,null));}
    final class Stream extends MediaDataSource {
        final String key;
        final long size;
        final byte[] block=new byte[512*1024];
        long start=-1;
        int length;
        volatile boolean closed;
        volatile HttpsURLConnection active;
        Stream(String k,long bytes){key=k;size=bytes;}
        public long getSize(){return size;}
        public void close(){closed=true;HttpsURLConnection c=active;if(c!=null)c.disconnect();}
        public synchronized int readAt(long pos,byte[] dst,int offset,int count)throws IOException{
            if(closed||pos<0||pos>=size)return -1;
            if(count==0)return 0;
            if(start<0||pos<start||pos>=start+length){
                int need=(int)Math.min(size-pos,block.length);
                long end=pos+need-1;
                HttpsURLConnection c=connection("cinema/"+key);
                active=c;
                try{
                    if(closed)return -1;
                    c.setRequestProperty("Range","bytes="+pos+"-"+end);
                    if(c.getResponseCode()!=206||!("bytes "+pos+"-"+end+"/"+size).equals(c.getHeaderField("Content-Range")))throw new IOException("Range unavailable");
                    start=-1;
                    try(DataInputStream in=new DataInputStream(c.getInputStream())){in.readFully(block,0,need);}
                    start=pos;length=need;
                }finally{active=null;c.disconnect();}
            }
            int delta=(int)(pos-start),n=Math.min(count,length-delta);
            System.arraycopy(block,delta,dst,offset,n);
            return n;
        }
    }
}
