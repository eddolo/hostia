package local.hostia.hub;

import java.io.IOException;
import java.util.*;

public final class CameraScanTest {
    static CameraScan.Item image(String name,long length){
        return new CameraScan.Item(name,name,false,length,1);
    }
    static CameraScan.Item dir(String name){
        return new CameraScan.Item(name,name,true,0,0);
    }
    static final class Fixture implements CameraScan.Source {
        final Map<String,List<CameraScan.Item>> tree=new HashMap<>();
        final List<String> opened=new ArrayList<>(),copied=new ArrayList<>();
        boolean active=true;
        public boolean active(){return active;}
        public void list(String folder,CameraScan.Visitor visitor)throws IOException{
            opened.add(folder);
            if(!tree.containsKey(folder))throw new IOException();
            for(CameraScan.Item item:tree.get(folder)){
                if(!visitor.visit(item))break;
            }
        }
        public String copy(CameraScan.Item photo){
            copied.add(photo.name);
            switch(photo.name){
                case "same.jpg":return "DUPLICATE";
                case "busy.jpg":return "SKIP";
                case "stop.jpg":active=false;break;
                case "private.jpg":return "SHARED";
            }
            return "SAVED";
        }
        CameraScan scan(boolean nested)throws Exception{
            CameraScan run=new CameraScan(this,nested);
            run.run("root");
            return run;
        }
    }
    public static void main(String[] args)throws Exception{
        Fixture f=new Fixture();
        f.tree.put("root",Arrays.asList(image("direct.JPEG",100),dir("album"),dir(".hidden"),
            image(".secret.png",1),image("bad.webp",0),image("big.jpg",33554433),image("skip.txt",1)));
        f.tree.put("album",Arrays.asList(image("same.jpg",100),image("busy.jpg",10),dir("broken"),
            dir("private"),image("good.webp",33554432),dir("root")));
        f.tree.put("private",Arrays.asList(image("private.jpg",1),image(".nomedia",0)));
        CameraScan run=f.scan(false);
        assert run.saved==1&&run.message==null;
        assert f.opened.equals(Arrays.asList("root"));
        assert f.copied.equals(Arrays.asList("direct.JPEG"));
        f.opened.clear();f.copied.clear();
        run=f.scan(true);
        assert run.saved==2&&run.skipped==8&&run.message==null : run.skipped;
        assert f.opened.equals(Arrays.asList("root","album","broken","private"));
        assert f.copied.equals(Arrays.asList("direct.JPEG","same.jpg","busy.jpg","good.webp"));
        f=new Fixture();
        f.tree.put("root",Arrays.asList(image("ignored.png",2),image(".NOMEDIA",0)));
        assert f.scan(true).message.contains(".nomedia")&&f.copied.isEmpty();
        f=new Fixture();
        f.tree.put("root",Arrays.asList(image("private.jpg",2),image("other.jpg",5)));
        assert f.scan(true).message.contains("sharing")&&f.copied.size()==1;
        f=new Fixture();
        f.tree.put("root",Arrays.asList(image("stop.jpg",1),dir("unread"),image("later.png",1)));
        run=f.scan(true);
        assert f.opened.size()==1&&f.copied.size()==1;
        f=new Fixture();
        f.tree.put("root",Arrays.asList(dir("1")));
        for(int i=1;i<=CameraScan.DEPTH;i++)
            f.tree.put(""+i,Arrays.asList(dir(""+(i+1)),image(i+".png",1)));
        run=f.scan(true);
        assert run.saved==8&&run.skipped==1;
        assert f.opened.size()==9;
        f=new Fixture();
        f.tree.put("root",Collections.nCopies(CameraScan.LIMIT+1,image("big.jpg",1)));
        run=f.scan(true);
        assert run.message.contains("20,000")&&f.copied.isEmpty();
        System.out.println("Android camera scope, markers, nested errors, cancellation, privacy and bounds passed");
    }
}
