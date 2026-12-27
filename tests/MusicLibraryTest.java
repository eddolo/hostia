package local.hostia.tv;

import org.json.*;
import java.util.*;

// Compile with tv/Library.java, tv/Captions.java and the Android JSON library.
class Hub {
    String token="synthetic-viewer";
    JSONObject get(String path){throw new AssertionError(path);}
    String api(String path, JSONObject body){
        if(body!=null)throw new AssertionError("Library reads only");
        switch(path){
            case "cinema/playlists":return "[{\"id\":51,\"name\":\"Evening\",\"tracks\":[4123456789123456,777,4]},{\"id\":52,\"name\":\"Evening\",\"tracks\":[]}]";
            case "cinema/watchlist":return "[\"disk4\"]";
            case "cinema/progress":return "[{\"key\":\"disk5\",\"seconds\":57,\"length\":60},{\"key\":\"disk6\",\"seconds\":56,\"length\":60}]";
            default:throw new AssertionError(path);
        }
    }
}
public class MusicLibraryTest {
    static final String KEY="0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    static final class PlaybackHub extends Hub{
        final List<String> calls=new ArrayList<>();
        boolean deny,changeUser;
        Runnable inFlight;
        @Override String api(String path,JSONObject body){
            if(path.equals("cinema")){
                if(body.optLong("id")!=6||!"disk".equals(body.optString("source")))throw new AssertionError("Wrong title");
                calls.add("open");
                if(changeUser)token="another-viewer";
                return JSONObject.quote(KEY);
            }
            if(path.equals("cinema/progress")){
                if(!KEY.equals(body.optString("key"))||!(body.optDouble("length")>0))throw new AssertionError("Invalid write");
                calls.add("save "+body.optDouble("seconds"));
                Runnable next=inFlight;inFlight=null;if(next!=null)next.run();
                if(deny)throw new IllegalStateException("Rejected");
            }else if(path.equals("cinema/stop/"+KEY))calls.add("stop");
            else throw new AssertionError("Unexpected action "+path);
            return "";
        }
        void verify(String... actions){
            if(!calls.equals(Arrays.asList(actions)))throw new AssertionError("Unexpected playback actions "+calls);
            calls.clear();
        }
    }
    static void history(Library library)throws Exception{
        Library.Film film=library.all.get(1);
        if(library.all.get(0).position!=0||film.position!=56000||film.duration!=60000)
            throw new AssertionError("Near-end history should not offer Resume");
        if(Library.resumeAt(1000,3000)!=0||Library.resumeAt(1500,3000)!=1500||Library.resumeAt(2000,3000)!=0||
           Library.resumeAt(56999,60000)!=56999||Library.resumeAt(57000,60000)!=0||
           Library.resumeAt(7079999,7200000)!=7079999||Library.resumeAt(7080000,7200000)!=0)
            throw new AssertionError("Resume boundaries");
        PlaybackHub hub=new PlaybackHub();
        ArrayDeque<Runnable> worker=new ArrayDeque<>();
        Runnable drain=()->{while(!worker.isEmpty())worker.remove().run();};
        Runnable failed=()->{throw new AssertionError("Unexpected write failure");};
        Library.Progress ended=new Library.Progress(hub,film,KEY,worker::add,failed);
        ended.save(12000,60000);ended.save(23000,60000);
        // A player can signal completion before the reported duration. A late
        // pause must not overwrite the completed title with an old timestamp.
        ended.finish(23000,60000,true);ended.save(23000,60000);ended.finish(23000,60000,false);
        if(film.position!=0)throw new AssertionError("Completed title retained");
        drain.run();hub.verify("save 0.0","stop");
        Library.Progress credits=new Library.Progress(hub,film,KEY,worker::add,failed);
        hub.inFlight=()->credits.finish(57000,60000,false);
        credits.save(42000,60000);drain.run();
        hub.verify("save 42.0","save 0.0","stop");
        Library.Progress unknown=new Library.Progress(hub,film,KEY,worker::add,failed);
        unknown.finish(-1,0,true);drain.run();hub.verify("save 0.0","stop");
        Library.Progress interrupted=new Library.Progress(hub,film,KEY,worker::add,failed);
        interrupted.save(19000,60000);interrupted.finish(-1,60000,false);
        drain.run();hub.verify("save 19.0","stop");
        if(film.position!=19000)throw new AssertionError("Playback error cleared progress");
        film.saved=true;hub.deny=true;
        try{Library.Progress.remove(hub,film,hub.token);throw new AssertionError("Denied removal");}
        catch(IllegalStateException expected){}
        hub.verify("open","save 0.0","stop");
        if(!film.saved||film.position!=19000)throw new AssertionError("Failed removal changed local data");
        int[] notices={0};
        Library.Progress offline=new Library.Progress(hub,film,KEY,worker::add,()->notices[0]++);
        offline.finish(19000,60000,false);drain.run();
        hub.verify("save 19.0","stop");
        if(notices[0]!=1)throw new AssertionError("Failed final write must warn once");
        hub.deny=false;
        Library.Progress.remove(hub,film,hub.token);hub.verify("open","save 0.0","stop");
        if(!film.saved)throw new AssertionError("Removal modified watchlist");
        Library.Progress stale=new Library.Progress(hub,film,KEY,worker::add,failed);
        stale.finish(32000,60000,false);hub.token="different-user";drain.run();hub.verify();
        hub.changeUser=true;
        try{Library.Progress.remove(hub,film,hub.token);throw new AssertionError("Cross-session removal");}
        catch(java.io.IOException expected){}
        hub.verify("open");
        System.out.println("TV resume boundaries, completion, key ordering and single-title removal passed");
    }
    public static void main(String[] args)throws Exception{
        JSONArray media=new JSONArray();
        media.put(new JSONObject().put("id",4).put("name","Air.wav").put("size",100));
        media.put(new JSONObject().put("id",4123456789123456L).put("name","Wave.flac").put("size",100));
        media.put(new JSONObject().put("id",5).put("name","Coast (1996).mp4").put("size",100));
        media.put(new JSONObject().put("id",6).put("name","Coast (2001).mp4").put("size",100));
        media.put(new JSONObject().put("id",7).put("name","Coast (ENG Subs)-en.srt").put("video_id",5).put("size",100));
        media.put(new JSONObject().put("id",8).put("name","Coast (2001).it.vtt").put("size",100));
        Library l=new Library(new Hub(),media);
        if(l.all.get(0).tracks.size()!=1||!l.all.get(0).tracks.get(0).path.equals("cinema/subtitle/7")
            ||l.all.get(1).tracks.size()!=1||!l.all.get(1).tracks.get(0).path.equals("cinema/subtitle/8"))
            throw new AssertionError("Hub caption associations and legacy suffixes");
        System.out.println("TV caption IDs and legacy filename fallback passed");
        List<Library.Film> order=l.playlists.get("51");
        if(l.playlists.size()!=2||!l.playlists.get("52").isEmpty()||!"Evening".equals(l.playlistNames.get("51")))
            throw new AssertionError("Names must not be used as identities");
        if(order.size()!=2||!order.get(0).name.equals("Wave")||!order.get(1).saved||order.get(1)!=l.songs.get(0))
            throw new AssertionError("Expected saved order, skipping missing files and preserving likes");
        System.out.println("TV playlist identity, order, missing songs, 52-bit IDs and likes passed");
        history(l);
    }
}
