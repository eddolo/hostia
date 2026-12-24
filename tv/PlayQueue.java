package local.hostia.tv;

import java.util.*;
import java.util.regex.*;
import local.hostia.tv.Library.Film;

// A queue is a snapshot of the signed-in library. Going back retraces a shuffle.
final class PlayQueue {
    static final String[] MODES={"Same folder","Random","Similar titles","All videos"};
    private static final Pattern EPISODE=Pattern.compile("(?i)\\b(?:s\\d+\\s*e\\d+|season\\s*\\d+|ep(?:isode)?\\s*\\d+|part\\s*\\d+|\\d+)\\b.*");
    private static final Pattern NUMBER=Pattern.compile("\\d+");
    private final List<Film> films=new ArrayList<>();
    static String series(String name){
        return EPISODE.matcher(name).replaceFirst("").toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{L}\\p{N}]+"," ").trim();
    }
    private static String order(String name){
        Matcher match=NUMBER.matcher(name.toLowerCase(Locale.ROOT));
        StringBuffer result=new StringBuffer();
        while(match.find()){
            String digits=match.group().replaceFirst("^0+(?!$)","");
            match.appendReplacement(result,String.format(Locale.ROOT,"%05d",digits.length())+digits);
        }
        return match.appendTail(result).toString();
    }
    PlayQueue(List<Film> all,Film first,int mode){
        String group=series(first.name);
        Map<Film,String> keys=new HashMap<>();
        for(Film f:all){
            if(mode==0&&(!first.source.equals(f.source)||!first.folder.equals(f.folder)))continue;
            if(mode==2&&f!=first&&(group.isEmpty()||!group.equals(series(f.name))))continue;
            films.add(f);
            if(mode!=1)keys.put(f,order(f.name));
        }
        if(mode==1){
            films.remove(first);Collections.shuffle(films);films.add(0,first);
        }else films.sort(Comparator.comparing(keys::get));
    }
    Film step(Film current,int delta){
        int i=films.indexOf(current),next=i+delta;
        return i<0||next<0||next>=films.size()?null:films.get(next);
    }
}
