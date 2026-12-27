package local.hostia.tv;

import android.content.Context;
import android.content.SharedPreferences;

// Slot zero is the original app store. Never migrate or copy an encrypted session.
// A profile is a remembered viewer on this screen, not a separate device login.
final class Profiles {
    static final int LIMIT=8;
    private final SharedPreferences index;
    private final SharedPreferences[] slots=new SharedPreferences[LIMIT];

    Profiles(Context context){
        index=context.getSharedPreferences("hostia.viewer.index",Context.MODE_PRIVATE);
        for(int i=0;i<LIMIT;i++){
            slots[i]=context.getSharedPreferences(i==0?"hostia":"hostia.viewer."+i,Context.MODE_PRIVATE);
        }
    }
    SharedPreferences active(){
        int i=index.getInt("active",0);
        return slots[i>=0&&i<LIMIT?i:0];
    }
    void select(SharedPreferences slot){
        for(int i=0;i<LIMIT;i++)if(slots[i]==slot){
            index.edit().putInt("active",i).apply();
            return;
        }
        throw new IllegalArgumentException("Unknown profile");
    }
    SharedPreferences[] saved(){return slots.clone();}
    boolean any(){
        for(SharedPreferences slot:slots)if(slot.contains("address"))return true;
        return false;
    }
    SharedPreferences empty(){
        for(SharedPreferences slot:slots)if(!slot.contains("address"))return slot;
        return null;
    }
    SharedPreferences forViewer(String address,String pin,String user){
        for(SharedPreferences slot:slots){
            if(address.equals(slot.getString("address",""))&&pin.equals(slot.getString("pin",""))
                    &&user.equals(slot.getString("user","")))return slot;
        }
        return empty();
    }
}
