package local.hostia.tv;

// Plain JVM, offline. Compile with tv/TemporaryLink.java.
public final class TemporaryLinkTest {
    static void check(String text,String expected){
        String actual=TemporaryLink.origin(text);
        if(expected==null?actual!=null:!expected.equals(actual))throw new AssertionError(text+" -> "+actual);
    }
    public static void main(String[] args){
        for(String suffix:new String[]{"trycloudflare.com","ngrok-free.app","ngrok-free.dev","ngrok.app","ngrok.dev"}){
            String host="north-fox-7."+suffix;
            String expected="https://"+host;
            check(host,expected);
            check(host+"/",expected);
            check(" HTTPS://North-Fox-7."+suffix+"/ ",expected);
            check("a."+suffix,"https://a."+suffix);
            if(!TemporaryLink.provider(expected).equals(suffix.equals("trycloudflare.com")?"Cloudflare":"ngrok"))
                throw new AssertionError("Provider label");
            String id=suffix.equals("trycloudflare.com")?"cloudflare":"ngrok";
            if(!TemporaryLink.matchesHub(expected,"hostia-hub",id)||
                TemporaryLink.matchesHub(expected,"hostia-hub",id.equals("cloudflare")?"ngrok":"cloudflare")||
                TemporaryLink.matchesHub(expected,"hostia-hub","")||
                TemporaryLink.matchesHub(expected,"other",id)||
                TemporaryLink.matchesHub("https://example.org","hostia-hub",id))
                throw new AssertionError("Hub and provider must match");
            for(String invalid:new String[]{suffix,"."+suffix,"-a."+suffix,"a-."+suffix,"xn--abc."+suffix,
                    "a_b."+suffix,"a.."+suffix,"a ."+suffix,"a.b."+suffix,host+".","www."+host,host+".example",
                    "user@"+host,host+"@example.org","https://alice:password@"+host,"http://"+host,
                    "//"+host,"https://https://"+host,host+":443",host+":47832",host+":47834",
                    host+"/api/status",host+"//",host+"/../",host+"?x",host+"#code",host+"/#tv=x",
                    host+"\\",host+"/%2F","a%2E"+suffix,"a\uFF0E"+suffix,host+"\n","\t"+host,
                    "a\u200B."+suffix,"a\0."+suffix,"K."+suffix})check(invalid,null);
        }
        String label=new String(new char[63]).replace('\0','a');
        check(label+".ngrok.dev","https://"+label+".ngrok.dev");
        check(label+"a.ngrok.dev",null);
        for(String invalid:new String[]{null,"","127.0.0.1:47832","https://[::1]:47834",
                "test.trycloudflare.org","test.ngrok.io","foo.ngrokfree.app","name.ngrok-free.com"})check(invalid,null);
        if(!TemporaryLink.json("application/json")||!TemporaryLink.json("Application/JSON ; charset=utf-8"))
            throw new AssertionError("JSON parameters");
        for(String type:new String[]{null,"","text/html; charset=utf-8","application/jsonp","text/html, application/json"})
            if(TemporaryLink.json(type))throw new AssertionError("Invalid content type "+type);
    }
}
