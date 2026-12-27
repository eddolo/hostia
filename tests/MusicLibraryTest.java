package local.hostia.tv;

import org.json.*;
import java.util.*;

// Compile with tv/Library.java, tv/Captions.java and the Android JSON library.
final class Hub {
    JSONObject get(String path){throw new AssertionError(path);}
    String api(String path, JSONObject body){
        if(body!=null)throw new AssertionError("Library reads only");
        switch(path){
            case "cinema/playlists":return "[{\"id\":51,\"name\":\"Evening\",\"tracks\":[4123456789123456,777,4]},{\"id\":52,\"name\":\"Evening\",\"tracks\":[]}]";
            case "cinema/watchlist":return "[\"disk4\"]";
            case "cinema/progress":return "[]";
            default:throw new AssertionError(path);
        }
    }
}
public class MusicLibraryTest {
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
    }
}
