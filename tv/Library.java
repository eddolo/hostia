package local.hostia.tv;
import java.util.*;
import java.util.concurrent.Executor;
import org.json.*;

final class Library {
    static final class Film {
        final String name,source,folder,key,note,format,artist,record,genre;
        final long id,size;
        final boolean cover,compatible;
        boolean saved;
        final List<Captions.Track> tracks=new ArrayList<>();
        int position,duration;
        Film(JSONObject data,String src,String group)throws Exception{
            String file=data.getString("name");
            JSONObject tags=data.optJSONObject("tags");
            artist=tag(tags,"artist");
            record=tag(tags,"album");
            genre=tag(tags,"genre");
            format=file.substring(file.lastIndexOf('.')+1).toUpperCase(Locale.ROOT);
            name=file.substring(0,file.lastIndexOf('.')).replace('_',' ').replace('.',' ');
            id=data.getLong("id");size=data.getLong("size");
            compatible=data.optBoolean("compatible");cover=data.optBoolean("cover");source=src;folder=group;key=source+id;
            note=data.isNull("description")?"":data.optString("description","");
        }
        private static String tag(JSONObject tags,String key){
            if(tags==null||!(tags.opt(key) instanceof String))return "";
            return tags.optString(key).trim().replaceAll("\\s+"," ");
        }
        JSONObject json()throws Exception{return new JSONObject().put("source",source).put("id",id);}
    }

    // Built on the library worker. Buckets contain the same Film instances as
    // the playlist and watchlist, never extra copies of tracks or their likes.
    static final class MusicIndex {
        static final int FOLDERS=0,ARTISTS=1,ALBUMS=2,GENRES=3,PLAYLISTS=4;
        static String clean(String path){
            int split=Math.max(path.lastIndexOf('/'),path.lastIndexOf('\\'));
            return path.substring(split+1).replace('_',' ');
        }
        static String origin(String path){
            int cut=Math.max(path.lastIndexOf('/'),path.lastIndexOf('\\'));
            if(cut<0)return "Music";
            String parent=path.substring(0,cut).replace('\\','/').replace('_',' ');
            return parent.startsWith("Music/")?parent.substring(6):parent;
        }
        static String fold(String text){
            String lower=text.replace('_',' ').toLowerCase(Locale.ROOT);
            String result=java.text.Normalizer.normalize(lower,java.text.Normalizer.Form.NFD);
            StringBuilder plain=new StringBuilder(result.length());
            for(int i=0;i<result.length();i++){
                char c=result.charAt(i);
                if(Character.getType(c)!=Character.NON_SPACING_MARK)plain.append(c);
            }
            return plain.toString();
        }
        static final class Group {
            final String key,title,detail,search;
            final List<Film> tracks=new ArrayList<>();
            Film cover;
            Group(String key,String title,String detail){
                this.key=key;this.title=title;this.detail=detail;search=fold(title+" "+detail);
            }
        }
        private final List<Map<String,Group>> groups=new ArrayList<>();
        private final List<List<String>> ordered=new ArrayList<>();
        private final Map<String,String> search=new HashMap<>();
        private final Map<String,Group> records=new HashMap<>();
        private Group add(int mode,String key,String title,String detail,Film song){
            Group group=groups.get(mode).computeIfAbsent(key,k->new Group(k,title,detail));
            group.tracks.add(song);
            if(group.cover==null&&song.cover)group.cover=song;
            return group;
        }
        MusicIndex(List<Film> songs){
            for(int m=0;m<PLAYLISTS;m++)groups.add(new HashMap<>());
            for(Film song:songs){
                String path=song.folder.isEmpty()?"Music":song.folder;
                String artist=song.artist.toLowerCase(Locale.ROOT);
                String record=song.record.toLowerCase(Locale.ROOT);
                String genre=song.genre.toLowerCase(Locale.ROOT);
                String folder=clean(path),parent=origin(path);
                add(FOLDERS,path,folder,parent,song);
                add(ARTISTS,artist.isEmpty()?"?":"+"+artist,artist.isEmpty()?"Unknown artist":song.artist,"Artists",song);
                // Folder paths stay case-sensitive. A folder is a fallback, never an invented tag.
                Group album=record.isEmpty()
                    ?add(ALBUMS,"?"+path,folder,"Folder · "+parent,song)
                    :add(ALBUMS,"+"+record+"\n"+(artist.isEmpty()?"?"+path:"+"+artist),song.record,
                        artist.isEmpty()?"Folder · "+folder:song.artist,song);
                records.put(song.key,album);
                add(GENRES,genre.isEmpty()?"?":"+"+genre,genre.isEmpty()?"Unknown genre":song.genre,"Genres",song);
                search.put(song.key,fold(song.name+" "+path+" "+song.artist+" "+song.record+" "+song.genre));
            }
            for(Map<String,Group> map:groups){
                List<Group> sorted=new ArrayList<>(map.values());
                sorted.sort((a,b)->{
                    int order=compareNames(a.search,b.search);
                    return order==0?a.key.compareTo(b.key):order;
                });
                List<String> keys=new ArrayList<>(sorted.size());
                for(Group group:sorted)keys.add(group.key);
                ordered.add(Collections.unmodifiableList(keys));
            }
        }
        List<String> keys(int mode){return ordered.get(mode);}
        Group group(int mode,String key){return groups.get(mode).get(key);}
        Group album(Film song){return records.get(song.key);}
        // Session-only, bounded by collection rather than by the size of the library.
        static final class Place {
            String key="";
            int index,column,y,first;
        }
        // Keep the neighbouring rows on screen when crossing a window boundary.
        static final int ROWS=40;
        static int window(int target,int size,int first){
            int last=Math.max(0,size-ROWS);
            first=Math.max(0,Math.min(last,first));
            if(target<first)return Math.max(0,target-ROWS/2+1);
            if(target>=first+ROWS)return Math.min(last,target-ROWS/2);
            return first;
        }
        private final LinkedHashMap<String,Place> positions=new LinkedHashMap<>(32,.75f,true);
        Place place(int mode,String collection,boolean liked,String query){
            String id=(liked?"liked":collection.isEmpty()?"all":mode+":"+collection)+"\0"+query;
            Place place=positions.computeIfAbsent(id,ignored->new Place());
            if(positions.size()>32)positions.remove(positions.keySet().iterator().next());
            return place;
        }
        void restore(MusicIndex previous){positions.putAll(previous.positions);}
        static int locate(List<Film> tracks,String key,int fallback){
            if(!key.isEmpty())for(int i=0;i<tracks.size();i++)if(tracks.get(i).key.equals(key))return i;
            return Math.max(0,Math.min(fallback,tracks.size()-1));
        }
        // Replace stale metadata and remove unavailable tracks. Never start a
        // different song automatically when the current track was withdrawn.
        static int reconcile(List<Film> queue,int cursor,List<Film> songs){
            if(queue.isEmpty())return 0;
            Map<String,Film> fresh=new HashMap<>();
            for(Film song:songs)fresh.put(song.key,song);
            int playing=-1,kept=0;
            for(int i=0;i<queue.size();i++){
                Film song=fresh.get(queue.get(i).key);
                if(song==null)continue;
                if(i==cursor)playing=kept;
                queue.set(kept++,song);
            }
            queue.subList(playing<0?0:kept,queue.size()).clear();
            return playing;
        }
        static boolean contains(String text,String[] terms){
            for(String term:terms)if(!text.contains(term))return false;
            return true;
        }
        boolean matches(Film song,String[] terms){
            return terms.length==0||contains(search.get(song.key),terms);
        }
        static String[] terms(String query){
            return query.trim().isEmpty()?new String[0]:fold(query.trim()).split("\\s+");
        }
        // Compare numeric runs without parsing into a fixed-size integer.
        static int compareNames(String a,String b){
            int i=0,j=0;
            while(i<a.length()&&j<b.length()){
                char x=a.charAt(i),y=b.charAt(j);
                if(x>='0'&&x<='9'&&y>='0'&&y<='9'){
                    int p=i,q=j;
                    while(i<a.length()&&a.charAt(i)>='0'&&a.charAt(i)<='9')i++;
                    while(j<b.length()&&b.charAt(j)>='0'&&b.charAt(j)<='9')j++;
                    while(p<i-1&&a.charAt(p)=='0')p++;
                    while(q<j-1&&b.charAt(q)=='0')q++;
                    if(i-p!=j-q)return (i-p)-(j-q);
                    while(p<i){int d=a.charAt(p++)-b.charAt(q++);if(d!=0)return d;}
                }else{
                    int d=Character.toLowerCase(x)-Character.toLowerCase(y);
                    if(d!=0)return d;
                    i++;j++;
                }
            }
            return (a.length()-i)-(b.length()-j);
        }
    }
    static String openKey(Hub hub,Film film)throws Exception{
        String key=(String)new JSONTokener(hub.api("cinema",film.json())).nextValue();
        if(!key.matches("[0-9a-f]{64}"))throw new java.io.IOException();
        return key;
    }

    // Use the same rule for local playback and history from older clients.
    // Let long films resume until the last two minutes, short clips until the
    // last 5%, and respect the hub's minimum one-second margin at both ends.
    static int resumeAt(int position,int length){
        if(position<=1000)return 0;
        int tail=Math.max(1000,Math.min(120000,length/20));
        return length>0&&position>=length-tail?0:position;
    }

    static final class Progress {
        final Hub hub;
        final Film film;
        final String key,session;
        final Executor tasks;
        final Runnable failed;
        private volatile int revision;
        private boolean closed;
        Progress(Hub hub,Film film,String key,Executor tasks,Runnable failed){
            this.hub=hub;this.film=film;this.key=key;session=hub.token;
            this.tasks=tasks;this.failed=failed;
        }
        private static void write(Hub h,String key,int position,int duration)throws Exception{
            // Zero explicitly forgets only this playback. A completed stream
            // with no reported duration still needs a positive API length.
            h.api("cinema/progress",new JSONObject().put("key",key).put("seconds",position/1000.0)
                .put("length",duration>0?duration/1000.0:1.0));
        }
        private static void stop(Hub h,String key,String session){
            if(session.isEmpty()||!session.equals(h.token))return;
            try{h.api("cinema/stop/"+key,new JSONObject());}catch(Exception ignored){}
        }
        // Run on the same serial worker as player and thumbnail key acquisition.
        // Older hubs require a playback key, and cinema/clear erases every title.
        static void remove(Hub h,Film f,String session)throws Exception{
            if(session.isEmpty()||!session.equals(h.token))throw new java.io.IOException();
            String key=openKey(h,f);
            try{
                if(!session.equals(h.token))throw new java.io.IOException();
                write(h,key,0,f.duration);
            }finally{stop(h,key,session);}
        }
        void save(int position,int duration){
            if(!closed&&position>=0&&duration>0)submit(resumeAt(position,duration),duration,false);
        }
        void finish(int position,int duration,boolean completed){
            if(closed)return;
            closed=true;
            if(completed)submit(0,duration,true);
            else if(position>=0&&duration>0)submit(resumeAt(position,duration),duration,true);
            // Failed/unprepared players must not erase a valid checkpoint.
            else tasks.execute(()->stop(hub,key,session));
        }
        private void submit(int position,int duration,boolean last){
            film.position=position;
            int order=++revision;
            tasks.execute(()->{
                // Drop superseded checkpoints. The single TV worker completes
                // any in-flight write before this final write and key release.
                if(order!=revision||session.isEmpty()||!session.equals(hub.token))return;
                try{write(hub,key,position,duration);}
                catch(Exception e){if(last&&session.equals(hub.token))failed.run();}
                finally{if(last)stop(hub,key,session);}
            });
        }
    }
    final Map<String,String> playlistNames=new HashMap<>();
    final Map<String,List<Film>> playlists=new HashMap<>();
    final List<Film> all=new ArrayList<>(),songs=new ArrayList<>();
    void add(JSONArray files,String src,String group)throws Exception{
        Map<String,List<Captions.Track>> byName=new HashMap<>();
        for(int i=0;i<files.length();i++){
            JSONObject f=files.getJSONObject(i);
            String name=f.optString("name","");
            long size=f.optLong("size");
            if(f.optBoolean("trash")||size<=0||size>Captions.MAX||f.optLong("received",size)!=size||
                    !name.matches("(?i).+\\.(srt|vtt)"))continue;
            String dir=group==null?f.optString("folder",""):group;
            String stem=name.substring(0,name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
            String id=f.getString("id");
            Captions.Track t=new Captions.Track(name,src.equals("disk")?"cinema/subtitle/"+id:
                    src.equals("drive")?"drive/"+id+"/0":"files/"+id);
            if(src.equals("disk")&&f.has("video_id")){
                byName.computeIfAbsent("disk:"+f.getLong("video_id"),k->new ArrayList<>()).add(t);
                continue;
            }
            String prefix=dir+"\0";
            byName.computeIfAbsent(prefix+stem,k->new ArrayList<>()).add(t);
            int dot=stem.lastIndexOf('.');
            if(dot>0&&stem.substring(dot+1).matches("[a-z]{2,3}(-[a-z]{2,4})?"))
                byName.computeIfAbsent(prefix+stem.substring(0,dot),k->new ArrayList<>()).add(t);
        }
        for(int i=0;i<files.length();i++){
            JSONObject f=files.getJSONObject(i);
            if(f.optBoolean("trash")||f.optLong("size")<=0||f.optLong("received",f.optLong("size"))!=f.optLong("size"))continue;
            if(f.getString("name").matches("(?i).+\\.(mp3|m4a|aac|flac|ogg|opus|wav)")){
                songs.add(new Film(f,src,f.optString("folder","Music")));continue;
            }
            if(!f.getString("name").matches("(?i).+\\.(mp4|m4v|mov|webm|ogv|mkv|avi|mpg|mpeg|ts|m2ts|flv|wmv|3gp)"))continue;
            Film film=new Film(f,src,group==null?f.optString("folder",""):group);
            String name=f.getString("name");
            String stem=name.substring(0,name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
            List<Captions.Track> available=byName.get(film.folder+"\0"+stem);
            List<Captions.Track> matched=byName.get(film.key.replaceFirst("^disk","disk:"));
            if(available!=null||matched!=null){
                if(available!=null)film.tracks.addAll(available);
                if(matched!=null)film.tracks.addAll(matched);
                film.tracks.sort(Comparator.comparingInt(t->t.name.length()));
            }
            all.add(film);
        }
    }
    // Only the authorized media listing describes the linked folder. The hub
    // intentionally sends the same unconfigured response for an unshared one.
    private static final class Listing {
        final boolean configured,online,partial,scanning;
        final JSONArray items;
        final String disk;
        Listing(JSONObject response)throws Exception{
            JSONArray rows=response.getJSONArray("items");
            // A legacy hub may supply just the items. Never infer a grant from
            // a status flag or carry items forward from the previous listing.
            configured=response.optBoolean("configured",rows.length()>0);
            online=configured&&response.optBoolean("online",true);
            scanning=configured&&response.optBoolean("scanning");
            partial=online&&response.optBoolean("partial");
            items=online?rows:new JSONArray();
            disk=items.toString();
        }
        boolean matches(Library shown){
            return shown!=null&&configured==shown.configured&&online==shown.online&&
                partial==shown.partial&&scanning==shown.scanning&&disk.equals(shown.disk);
        }
    }
    final boolean configured,online,offline,partial,scanning;
    final String disk;
    final MusicIndex music;
    // A passive poll must never trigger another scan. Even when the item list
    // is identical, finishing a scan or losing access must update both tabs.
    static Library load(Hub hub,Library shown)throws Exception{
        Listing listing=new Listing(hub.get("cinema/media"));
        return listing.matches(shown)?null:new Library(hub,listing);
    }
    Library(Hub hub)throws Exception{
        this(hub,new Listing(hub.get("cinema/media?refresh=true")));
    }
    Library(Hub hub,JSONArray items)throws Exception{
        this(hub,new Listing(new JSONObject().put("configured",true).put("items",items)));
    }
    private Library(Hub hub,Listing listing)throws Exception{
        configured=listing.configured;online=listing.online;partial=listing.partial;scanning=listing.scanning;
        offline=configured&&!online&&!scanning;
        disk=listing.disk;
        if(!online){
            music=new MusicIndex(songs);
            return;
        }
        add(listing.items,"disk",null);
        HashMap<String,Film> byKey=new HashMap<>();
        for(Film f:all)byKey.put(f.key,f);
        for(Film f:songs)byKey.put(f.key,f);
        JSONArray lists=new JSONArray(hub.api("cinema/playlists",null));
        for(int i=0;i<lists.length();i++){
            JSONObject item=lists.getJSONObject(i);
            String key=item.getString("id");
            playlistNames.put(key,item.getString("name"));
            List<Film> order=new ArrayList<>();
            JSONArray tracks=item.getJSONArray("tracks");
            for(int j=0;j<tracks.length();j++){
                Film t=byKey.get("disk"+tracks.getLong(j));
                if(t!=null)order.add(t);
            }
            playlists.put(key,order);
        }
        songs.sort((a,b)->MusicIndex.compareNames(a.name,b.name));
        music=new MusicIndex(songs);
        JSONArray saved=new JSONArray(hub.api("cinema/watchlist",null));
        for(int i=0;i<saved.length();i++){
            Film f=byKey.get(saved.getString(i));if(f!=null)f.saved=true;
        }
        JSONArray progress=new JSONArray(hub.api("cinema/progress",null));
        for(int i=0;i<progress.length();i++){
            JSONObject row=progress.getJSONObject(i);
            Film f=byKey.get(row.getString("key"));
            if(f!=null){
                f.duration=(int)(row.optDouble("length",0)*1000);
                f.position=resumeAt((int)(row.getDouble("seconds")*1000),f.duration);
            }
        }
        Collections.sort(all,(a,b)->a.name.compareToIgnoreCase(b.name));
    }
}
