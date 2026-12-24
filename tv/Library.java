package local.hostia.tv;
import java.util.*;
import org.json.*;

final class Library {
    static final class Film {
        final String name,source,folder,key,note,format;
        final long id,size;
        final boolean cover;
        boolean saved;
        int position,duration;
        Film(JSONObject data,String src,String group)throws Exception{
            String file=data.getString("name");
            format=file.substring(file.lastIndexOf('.')+1).toUpperCase(Locale.ROOT);
            name=file.substring(0,file.lastIndexOf('.')).replace('_',' ').replace('.',' ');
            id=data.getLong("id");size=data.getLong("size");
            cover=data.optBoolean("cover");source=src;folder=group;key=source+id;
            note=data.isNull("description")?"":data.optString("description","");
        }
        JSONObject json()throws Exception{return new JSONObject().put("source",source).put("id",id);}
    }
    final List<Film> all=new ArrayList<>();
    void add(JSONArray files,String src,String group)throws Exception{
        for(int i=0;i<files.length();i++){
            JSONObject f=files.getJSONObject(i);
            if(f.optBoolean("trash")||f.optLong("size")<=0||f.optLong("received",f.optLong("size"))!=f.optLong("size"))continue;
            if(!f.getString("name").matches("(?i).+\\.(mp4|m4v|mov|webm|ogv|mkv|avi)"))continue;
            all.add(new Film(f,src,group==null?f.optString("folder",""):group));
        }
    }
    Library(Hub hub)throws Exception{
        add(hub.get("cinema/media").getJSONArray("items"),"disk",null);
        JSONArray folders=hub.get("drive").getJSONArray("folders");
        for(int i=0;i<folders.length();i++){
            JSONObject f=folders.getJSONObject(i);
            add(f.getJSONArray("files"),"drive",f.getString("name"));
        }
        add(hub.get("library").getJSONArray("files"),"files","Shared files");
        HashMap<String,Film> byKey=new HashMap<>();
        for(Film f:all)byKey.put(f.key,f);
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
