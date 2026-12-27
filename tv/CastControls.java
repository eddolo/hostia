package local.hostia.tv;

// Null status means the sender predates status headers.
enum CastControls {
    LEGACY("Hostia Cast",true),
    OFF("Enable playback controls on the PC",false),
    WAITING("Connect Cast Remote on the shared tab",false),
    EXPIRED("Connection expired. Enable controls again on the PC",false),
    DISCONNECTED("Remote disconnected. Reconnect Cast Remote on the PC",false),
    CONNECTED("Playback controls connected",true),
    POINTER("Pointer connected",true);

    final String message;
    final boolean enabled;
    CastControls(String message,boolean enabled){this.message=message;this.enabled=enabled;}
    static CastControls read(String status){
        if(status==null)return LEGACY;
        switch(status){
        case "connected":return CONNECTED;
        case "pointer":return POINTER;
        case "waiting":return WAITING;
        case "expired":return EXPIRED;
        case "off":return OFF;
        default:return DISCONNECTED;
        }
    }
}
