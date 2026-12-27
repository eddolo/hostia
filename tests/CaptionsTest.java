package local.hostia.tv;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class CaptionsTest {
    private static Captions parse(String body)throws IOException{
        return new Captions(body.getBytes(StandardCharsets.UTF_8));
    }
    public static void main(String[] args)throws Exception{
        Captions srt=parse("\ufeff1\r\n00:00:04,000-->00:00:05,000\r\nSecond\r\n\r\n"+
            "2\r\n00:00:01,000 --> 00:00:06,000\r\n<i>First</i> &amp; &lt;last&gt;\r\nline two\r\n");
        String first="First & <last>\nline two";
        assert srt.at(999).isEmpty();
        assert srt.at(1000).equals(first);
        assert srt.at(4000).equals(first+"\nSecond");
        assert srt.at(4999).equals(first+"\nSecond");
        assert srt.at(5000).equals(first);
        assert srt.at(6000).isEmpty();
        assert srt.at(4123).equals(first+"\nSecond");
        assert srt.at(2000).equals(first);
        Captions vtt=parse("WEBVTT\n\nNOTE ignored\n00:00.000 --> 00:59.000\nSkip\n\n"+
            "00:01.000 --> 00:02.000 line:90%\n<c.green>OK</c>\n\n"+
            "00:02.000 --> 00:03.000\nNext");
        assert vtt.at(500).isEmpty()&&vtt.at(1000).equals("OK");
        assert vtt.at(2000).equals("Next")&&vtt.at(3000).isEmpty();
        for(byte[] invalid:new byte[][]{new byte[Captions.MAX+1],new byte[]{(byte)255},
                "00:05.000 --> 00:03.000\nEnd before start".getBytes(StandardCharsets.UTF_8)}){
            try{new Captions(invalid);throw new AssertionError();}catch(IOException expected){}
        }
        System.out.println("SRT, WebVTT, overlapping cues, reverse seeking and invalid caption limits passed");
    }
}
