package local.hostia.tv;
public final class CastControlsTest {
    public static void main(String[] args){
        assert CastControls.read(null)==CastControls.LEGACY;
        assert CastControls.read(null).enabled;
        assert CastControls.read("pointer")==CastControls.POINTER;
        assert CastControls.read("connected")==CastControls.CONNECTED;
        assert CastControls.read("pointer").enabled && CastControls.read("connected").enabled;
        for(String blocked:new String[]{"off","waiting","expired","disconnected","invalid",""})
            assert !CastControls.read(blocked).enabled;
        assert CastControls.read("expired")!=CastControls.read("waiting");
    }
}
