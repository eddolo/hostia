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
    final boolean tunnel;
    final SSLSocketFactory tls;
    final String fingerprint;
    volatile String token="", cookie="";
    static String normalize(String raw) throws IOException {
        String temporary=TemporaryLink.origin(raw);
        if(temporary!=null)return temporary;
        String s=raw.replace('\u00a0',' ').replace('\uff1a',':').replace('\uff0e','.').trim();
        if(s.isEmpty())throw new Rejected("Enter the hub IP or temporary HTTPS link.");
        if(s.contains("#")||s.contains("?")||s.contains("@"))
            throw new Rejected("Enter the address only. Leave out invitations, usernames and passwords.");
        s=s.replaceFirst("(?i)^https://","").replaceFirst("/$","").trim();
        s=s.replaceAll(" *([.:]) *","$1");
        String address="(?:[0-9]{1,3}(?:\\.[0-9]{1,3}){3}|\\[[0-9a-fA-F:]+\\])";
        if(s.matches(address))s+=":47832";
        if(!s.matches(address+":4783[24]"))
            throw new Rejected("Use an IP with port 47832 or 47834, or a Cloudflare or ngrok HTTPS link without a port or path.");
        s="https://"+s;
        URL u=new URL(s);
        String host=u.getHost();
        if(!host.contains(":") && !host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) throw new Rejected("Check the IP address.");
        if(!host.contains(":")){
            for(String part:host.split("\\."))
                if((part.length()>1 && part.startsWith("0")) || Integer.parseInt(part)>255)
                    throw new Rejected("Check each IP number. Use 0 to 255 without extra leading zeros.");
        }
        return "https://"+u.getAuthority();
    }
    static String address(String raw) throws IOException {
        String normalized=normalize(raw);
        if(TemporaryLink.origin(normalized)!=null)return normalized;
        URL u=new URL(normalized);
        InetAddress ip=InetAddress.getByName(u.getHost());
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
    // Fire OS 7 uses Android 9. Keep the hub on TLS 1.3 even there.
    private static SSLContext hubTLS()throws Exception{
        if(android.os.Build.VERSION.SDK_INT>=29)return SSLContext.getInstance("TLSv1.3");
        try{
            return SSLContext.getInstance("TLSv1.3",org.conscrypt.Conscrypt.newProvider());
        }catch(LinkageError|RuntimeException e){
            throw new Rejected("Could not load TLS 1.3. Check the TV app version and reinstall the signed update.");
        }
    }
    // Login attempts share the already approved transport, never mutable credentials.
    Hub(Hub verified){
        origin=verified.origin;tunnel=verified.tunnel;tls=verified.tls;fingerprint=verified.fingerprint;
    }
    volatile boolean cookieReturned;
    Hub(String input)throws Exception {
        origin=address(input);
        tunnel=TemporaryLink.origin(origin)!=null;
        if(tunnel){
            // The endpoint belongs to the provider. Leave platform trust and hostname checks intact.
            tls=null;fingerprint="";return;
        }
        Probe probe=new Probe();
        SSLContext preview=hubTLS();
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
        SSLContext context=hubTLS();
        context.init(null,factory.getTrustManagers(),null);
        tls=context.getSocketFactory();
    }
    void checkTemporaryLink()throws IOException{
        if(!tunnel)throw new Rejected("Check the temporary link.");
        try{
            JSONObject status=new JSONObject(api("status",null));
            if(!TemporaryLink.matchesHub(origin,status.optString("service"),status.optString("tunnel")))
                throw new Rejected("This link did not return the expected Hostia tunnel. Check with the owner.");
            if(status.optBoolean("paused")||!status.optBoolean("sharing")||!status.optBoolean("pairing"))
                throw new Rejected("Viewer pairing is unavailable. Ask the owner to check temporary sharing.");
        }catch(JSONException e){
            throw new Rejected("This link did not return a Hostia hub. Check with the owner.");
        }
    }
    HttpsURLConnection connection(String path)throws IOException{
        if(tunnel&&(path.startsWith("tv/")||path.startsWith("cast/")))
            throw new Rejected("TV approvals and Cast require a home network connection.");
        HttpsURLConnection c=(HttpsURLConnection)new URL(origin+"/api/"+path).openConnection();
        if(!tunnel)c.setSSLSocketFactory(tls);
        c.setInstanceFollowRedirects(false);c.setUseCaches(false);
        boolean shortPoll=path.startsWith("cast/view/")||path.startsWith("cast/input/");
        c.setConnectTimeout(shortPoll?2000:7000);c.setReadTimeout(shortPoll?2000:12000);
        c.setRequestProperty("Origin",origin);
        c.setRequestProperty("X-Hostia-TV","1");
        c.setRequestProperty("Accept-Encoding","identity");
        if(!token.isEmpty())c.setRequestProperty("Authorization","Bearer "+token);
        if(!tunnel&&!cookie.isEmpty())c.setRequestProperty("Cookie",cookie);
        return c;
    }
    void discardSession(String abandoned)throws IOException{
        HttpsURLConnection c=connection("logout");
        try{
            c.setRequestMethod("POST");
            c.setRequestProperty("Authorization","Bearer "+abandoned);
            c.getResponseCode();
        }finally{c.disconnect();}
    }
    static final class Rejected extends IOException {
        final boolean expired;
        Rejected(String message){this(message,false);}
        Rejected(String message,boolean expired){super(message);this.expired=expired;}
    }
    byte[] fetch(String path,JSONObject body)throws IOException{return fetch(path,body,null);}
    byte[] fetch(String path,JSONObject body,java.util.function.Consumer<String> remote)throws IOException{
        if(tunnel&&path.equals("login")&&(body==null||body.optString("code").trim().isEmpty()||
            body.optString("user").trim().isEmpty()||body.optString("password").isEmpty()||
            body.has("invitation")||body.has("remember")))
            throw new Rejected("Enter a viewer account, password and fresh pairing code.");
        HttpsURLConnection c=connection(path);
        boolean reusable=false;
        if(path.startsWith("cast/view/")){c.setRequestProperty("X-Hostia-Audio","1");c.setRequestProperty("X-Hostia-Pointer","1");}
        try{
            if(body!=null){
                c.setRequestMethod("POST");c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json");
                try(OutputStream out=c.getOutputStream()){out.write(body.toString().getBytes("UTF-8"));}
            }
            int status=c.getResponseCode();
            if(tunnel&&status>=300&&status<400)
                throw new Rejected("The temporary link redirected. Ask the owner for the current link.");
            if(tunnel&&status==200&&(path.equals("status")||path.equals("login"))&&!TemporaryLink.json(c.getContentType()))
                throw new Rejected("The provider returned a web page instead of Hostia. Check the link or try a different connection.");
            if(remote!=null&&(status==200||status==204))remote.accept(c.getHeaderField("X-Hostia-Remote"));
            if(status==404&&path.equals("tv/request"))return new byte[0];
            if(status==204){reusable=path.startsWith("cast/view/");return new byte[0];}
            if(status!=200){
                if(status==404&&path.equals("cinema/playlists"))return new byte[]{'[',']'};
                if(path.equals("party")){
                    if(status==400)throw new Rejected("Check the invite code and access to this video on the same hub.");
                    if(status==410)throw new Rejected("This party has ended. Ask for a new invite.");
                    if(status==409)throw new Rejected("Leave your current party before joining another.");
                    if(status==429)throw new Rejected("The room may be full. Wait a moment and try again.");
                }
                if(path.equals("cinema/compatible/cancel")&&status!=401)
                    throw new Rejected("Could not stop this job. Check its status with the hub owner.");
                if(path.equals("cinema/compatible")){
                    if(status==410)throw new Rejected("Conversion stopped. Press Play to start again.");
                    if(status==409)throw new Rejected("Enable Compatible playback on the hub in Cinema → More → Manage video folder.");
                    if(status==422)throw new Rejected("Preparation failed. Check FFmpeg and disk space on the hub.");
                    if(status==404)throw new Rejected("Update the hub to 0.41 or later and check folder access.");
                }
                if(path.equals("tv/start")&&(status==404||status==403))throw new Rejected("Use a local network hub on Hostia 0.38 or later. Manual sign-in still works.");
                if(path.equals("tv/poll")&&status==410)throw new Rejected("Request denied, expired or cancelled. Check with the owner.");
                if(status==429)throw new Rejected("Too many attempts. Wait a minute.");
                if(path.equals("login"))throw new Rejected("Sign-in failed. Check the account, password, pairing code and authenticator.");
                throw new Rejected("Access unavailable. Refresh Cinema or sign in again.",status==401||status==403);
            }
            if(!tunnel&&(path.equals("login")||path.equals("tv/poll"))){
                String value=c.getHeaderField("Set-Cookie");
                if(value!=null&&value.split(";")[0].matches("__Host-hostia-[0-9a-f]{24}=[0-9a-f]{64}")){cookie=value.split(";")[0];cookieReturned=true;}
            }
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buf=new byte[16384]; int n;
                while((n=in.read(buf))!=-1){
                    if(out.size()+n>(path.startsWith("cinema/cover/")?262144:8388608))throw new Rejected("Response too large.");
                    out.write(buf,0,n);
                }
                reusable=path.startsWith("cast/view/");
                return out.toByteArray();
            }
        }finally{if(!reusable)c.disconnect();}
    }
    String api(String path,JSONObject data)throws IOException{return new String(fetch(path,data),"UTF-8");}
    JSONObject get(String path)throws Exception{return new JSONObject(api(path,null));}
    final class Stream extends MediaDataSource {
        private final ReadAhead data;
        private volatile HttpsURLConnection active;
        Stream(String key,long size){this(key,size,false);}
        Stream(String key,long size,boolean preview){
            data=new ReadAhead(size,(start,end,sink)->{
                HttpsURLConnection c=connection("cinema/"+key);
                active=c;
                try{
                    if(dataClosed())return;
                    c.setRequestProperty("Range","bytes="+start+"-"+(end-1));
                    int status=c.getResponseCode();
                    ReadAhead.checkRange(status,c.getHeaderField("Content-Range"),start,end,size);
                    try(DataInputStream in=new DataInputStream(c.getInputStream())){
                        sink.consume(in);
                    }
                }finally{active=null;c.disconnect();}
            },preview);
        }
        private boolean dataClosed(){return data.closed;}
        public long getSize(){return data.size;}
        public int readAt(long pos,byte[] dst,int offset,int count)throws IOException{
            return data.read(pos,dst,offset,count);
        }
        public void close(){
            if(!data.stop())return;
            HttpsURLConnection c=active;
            if(c!=null)new Thread(c::disconnect,"Stop TV stream").start();
        }
        void warm()throws IOException{data.warm();}
        void tune(int ms){data.tune(ms);}
        void delayed(){data.delayed();}
        boolean waiting(){return data.waiting();}
        ReadAhead buffer(){return data;}
    }
}
