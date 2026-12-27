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
    static final class ListingHub extends Hub {
        JSONObject response;
        int manual,passive,extras;
        @Override JSONObject get(String path){
            if(path.equals("cinema/media"))passive++;
            else if(path.equals("cinema/media?refresh=true"))manual++;
            else throw new AssertionError(path);
            if(response==null)throw new IllegalStateException("Access rejected");
            return response;
        }
        @Override String api(String path,JSONObject body){
            extras++;
            return super.api(path,body);
        }
        void verify(int refresh,int polls,int metadata){
            if(manual!=refresh||passive!=polls||extras!=metadata)
                throw new AssertionError("Unexpected refresh/poll/metadata calls "+manual+"/"+passive+"/"+extras);
            manual=passive=extras=0;
        }
    }
    static void listingStatus(JSONArray items)throws Exception{
        ListingHub h=new ListingHub();
        h.response=new JSONObject().put("configured",true).put("online",false)
            .put("scanning",true).put("items",new JSONArray());
        Library first=new Library(h);
        if(!first.scanning||first.offline||first.partial||!first.configured||first.online)
            throw new AssertionError("A first scan is not an offline folder");
        h.verify(1,0,0);
        if(Library.load(h,first)!=null)throw new AssertionError("Repeated scan rebuilt the library");
        h.verify(0,1,0);
        h.response.put("online",true).put("items",items).put("partial",true);
        Library partial=Library.load(h,first);
        if(!partial.scanning||!partial.partial||partial.offline||partial.songs.size()!=2||partial.all.size()!=2)
            throw new AssertionError("An active rescan must keep the returned authorized snapshot usable");
        h.verify(0,1,3);
        h.response.put("scanning",false);
        Library scanned=Library.load(h,partial);
        if(scanned==null||scanned.scanning||!scanned.partial)
            throw new AssertionError("Scan completion lost when IDs did not change");
        h.response.put("partial",false);
        Library complete=Library.load(h,scanned);
        if(complete==null||complete.partial||!complete.online||complete.offline)
            throw new AssertionError("Partial status was not cleared");
        h.verify(0,2,6);
        if(Library.load(h,complete)!=null)throw new AssertionError("Unchanged listing rebuilt the library");
        h.verify(0,1,0);
        // A failed drive and a withdrawn share have different user-facing
        // meanings. Neither may retain titles, songs or playlist names.
        h.response.put("online",false);
        Library unplugged=Library.load(h,complete);
        if(!unplugged.offline||unplugged.online||!unplugged.all.isEmpty()||!unplugged.songs.isEmpty()
                ||!unplugged.playlists.isEmpty()||!unplugged.music.keys(2).isEmpty())
            throw new AssertionError("Offline folder retained old media");
        h.response.put("configured",false).put("online",true).put("scanning",true).put("partial",true);
        Library hidden=Library.load(h,unplugged);
        if(hidden.configured||hidden.online||hidden.offline||hidden.partial||hidden.scanning||
            !hidden.songs.isEmpty()||!hidden.all.isEmpty()||!hidden.playlistNames.isEmpty()||!"[]".equals(hidden.disk))
            throw new AssertionError("Unshared status or rows were exposed");
        h.verify(0,2,0);
        h.response=new JSONObject().put("items",items);
        Library legacy=Library.load(h,null);
        if(legacy.scanning||legacy.offline||legacy.partial||legacy.songs.size()!=2||legacy.all.size()!=2)
            throw new AssertionError("Legacy items-only listing");
        h.verify(0,1,3);
        h.response=null;
        try{Library.load(h,legacy);throw new AssertionError("Expected access error");}
        catch(IllegalStateException expected){}
        h.verify(0,1,0);
        System.out.println("TV linked music/video initial scan, partial status, offline, revoked access and passive polling passed");
    }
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
    static JSONObject song(long id,String name,String folder,String artist,String album,String genre)throws Exception{
        JSONObject tags=new JSONObject().put("artist",artist).put("album",album).put("genre",genre);
        return new JSONObject().put("id",id).put("name",name+".mp3").put("folder",folder)
            .put("size",1234).put("tags",tags);
    }
    static void shelves()throws Exception{
        JSONArray items=new JSONArray()
            .put(song(101,"10_Night","Music/One/Shared","North","Voyage","Jazz"))
            .put(song(102,"2_Matin","Music/One/Shared"," NORTH ","VOYAGE","jazz").put("cover",true))
            .put(song(103,"1_Sun","Music/Two/Shared","South","Voyage","Rock"))
            .put(song(104,"3_Étoile","Music/Places/Cloud_City","Hôtel","Paris","Jazz"))
            .put(song(105,"No tags","Music/Places/Unknown","","",""))
            .put(song(106,"Missing","Music/Places/Other",null,null,null))
            .put(song(107,"Uncredited","Music/Three/Anonymous","","Voyage","Rock"))
            .put(song(108,"Uncredited","Music/Four/Anonymous","","Voyage","Rock"));
        Library l=new Library(new Hub(),items);
        Library.MusicIndex index=l.music;
        if(index.keys(0).size()!=7||index.keys(1).size()!=4||index.keys(2).size()!=7||index.keys(3).size()!=3)
            throw new AssertionError("Colliding folder names, incomplete tags or duplicate albums");
        if(!"One".equals(index.group(0,"Music/One/Shared").detail)||
            !"Two".equals(index.group(0,"Music/Two/Shared").detail))
            throw new AssertionError("Folders missing parents");
        Library.Film second=l.songs.get(1),third=l.songs.get(2);
        Library.MusicIndex.Group record=index.album(second);
        if(second.id!=102||record.tracks.size()!=2||record.tracks.get(1).id!=101||record.cover!=second)
            throw new AssertionError("Album artist, numeric ordering or artwork");
        if(index.album(l.songs.get(0))==record||!index.album(l.songs.get(4)).detail.startsWith("Folder · "))
            throw new AssertionError("Album names are not unique and folder fallback must be labeled");
        if(!index.matches(third,Library.MusicIndex.terms("PARIS etoile  cloud Hotel"))||
            index.matches(third,Library.MusicIndex.terms("Jazz North")))
            throw new AssertionError("Accent-insensitive, multi-field search");
        if(Library.MusicIndex.compareNames("2","00002")!=0||
            Library.MusicIndex.compareNames("3 Way","10 Way")>=0||
            Library.MusicIndex.compareNames("10000000000000000000000","9999999999999999999999")<=0)
            throw new AssertionError("Numeric ordering");
        Library.MusicIndex.Place p=index.place(2,record.key,false,"");
        p.index=1;p.column=3;p.y=222;p.key=record.tracks.get(1).key;
        Library.MusicIndex fresh=new Library(new Hub(),items).music;
        if(!fresh.place(2,record.key,false,"").key.isEmpty())throw new AssertionError("Position leaked across libraries");
        fresh.restore(index);
        Library.MusicIndex.Place restored=fresh.place(2,record.key,false,"");
        if(!restored.key.equals("disk101")||restored.y!=222||restored.column!=3||
                fresh.place(2,record.key,false,"Jazz")==restored||
                Library.MusicIndex.locate(l.songs,restored.key,1)!=3||
                Library.MusicIndex.locate(record.tracks,"missing",99)!=1)
            throw new AssertionError("Wrong track, action or fallback after refresh");
        List<Library.Film> queue=new ArrayList<>(Arrays.asList(third,second,third,second));
        Library.Film updated=fresh.album(second).tracks.get(0);
        if(Library.MusicIndex.reconcile(queue,3,Collections.singletonList(updated))!=1||
           queue.size()!=2||queue.get(0)!=updated||queue.get(1)!=updated)
            throw new AssertionError("Queue order or current slot after refresh");
        if(Library.MusicIndex.reconcile(queue,1,Collections.singletonList(third))!=-1||!queue.isEmpty())
            throw new AssertionError("Removed current song still queued");
        System.out.println("TV album, genre, artist, folder identity, cover, search and focus anchors passed");
    }
    static void largeLibrary()throws Exception{
        JSONArray many=new JSONArray();
        for(int i=4095;i>=0;i--){
            int album=i/8;
            many.put(song(8000+i,"Track "+i,"Music/Artist "+album+"/Record "+album,
                "Artist "+album,"Record "+album,"Genre "+(album%4)));
        }
        Library l=new Library(new Hub(),many);
        Library.MusicIndex index=l.music;
        if(l.songs.size()!=4096||index.keys(0).size()!=512||index.keys(1).size()!=512||
            index.keys(2).size()!=512||index.keys(3).size()!=4||l.songs.get(4095).id!=12095||
            index.album(l.songs.get(4095)).tracks.get(7)!=l.songs.get(4095))
            throw new AssertionError("Large library index lost tracks");
        int first=0;
        for(int step=0;step<8192;step++){
            int target=step<4096?step:8191-step;
            int start=Library.MusicIndex.window(target,4096,first);
            if(target<start||target>=start+40||start<0||start>4056||Math.abs(first-start)>20)
                throw new AssertionError("Unexpected track window around "+target);
            first=start;
        }
        if(first!=0||Library.MusicIndex.window(40,41,0)!=1||Library.MusicIndex.window(2,3,1000)!=0)
            throw new AssertionError("Last row and short list after refresh");
        System.out.println("TV 4096-track library, 512 album and folder groups passed");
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
        listingStatus(media);
        history(l);
        shelves();
        largeLibrary();
    }
}
