package local.hostia.tv;
import java.util.*;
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
            artist=tags==null?"":tags.optString("artist","");
            record=tags==null?"":tags.optString("album","");
            genre=tags==null?"":tags.optString("genre","");
            format=file.substring(file.lastIndexOf('.')+1).toUpperCase(Locale.ROOT);
            name=file.substring(0,file.lastIndexOf('.')).replace('_',' ').replace('.',' ');
            id=data.getLong("id");size=data.getLong("size");
            compatible=data.optBoolean("compatible");cover=data.optBoolean("cover");source=src;folder=group;key=source+id;
            note=data.isNull("description")?"":data.optString("description","");
        }
        JSONObject json()throws Exception{return new JSONObject().put("source",source).put("id",id);}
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
    final String disk;
    Library(Hub hub)throws Exception{
        this(hub,hub.get("cinema/media?refresh=true").getJSONArray("items"));
    }
    Library(Hub hub,JSONArray items)throws Exception{
        disk=items.toString();
        add(items,"disk",null);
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
        songs.sort((a,b)->a.name.compareToIgnoreCase(b.name));
        JSONArray saved=new JSONArray(hub.api("cinema/watchlist",null));
        for(int i=0;i<saved.length();i++){
            Film f=byKey.get(saved.getString(i));if(f!=null)f.saved=true;
        }
        JSONArray progress=new JSONArray(hub.api("cinema/progress",null));
        for(int i=0;i<progress.length();i++){
            JSONObject row=progress.getJSONObject(i);
            Film f=byKey.get(row.getString("key"));
            if(f!=null){f.position=(int)(row.getDouble("seconds")*1000);f.duration=(int)(row.optDouble("length",0)*1000);}
        }
        Collections.sort(all,(a,b)->a.name.compareToIgnoreCase(b.name));
    }
}
