package local.hostia.tv;

import java.util.Locale;
import java.util.regex.Pattern;

// Parse before any IP keyboard corrections, URL decoding, DNS lookup or network request.
final class TemporaryLink {
    private static final Pattern HOST=Pattern.compile(
        "(?!xn--)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\."+
        "(?:trycloudflare\\.com|ngrok-free\\.(?:app|dev)|ngrok\\.(?:app|dev))");
    static String origin(String input){
        if(input==null||input.length()>256)return null;
        for(int i=0;i<input.length();i++){
            char c=input.charAt(i);
            if(c<' '||c>'~')return null;
        }
        String host=input.trim().toLowerCase(Locale.ROOT);
        if(host.startsWith("https://"))host=host.substring(8);
        if(host.endsWith("/"))host=host.substring(0,host.length()-1);
        return HOST.matcher(host).matches()?"https://"+host:null;
    }
    static boolean json(String contentType){
        return contentType!=null&&"application/json".equalsIgnoreCase(contentType.split(";",2)[0].trim());
    }
    static String provider(String origin){
        return origin.endsWith(".trycloudflare.com")?"Cloudflare":"ngrok";
    }
    static boolean matchesHub(String link,String service,String providerId){
        return link!=null&&link.equals(origin(link))&&"hostia-hub".equals(service)
            &&provider(link).toLowerCase(Locale.ROOT).equals(providerId);
    }
}
