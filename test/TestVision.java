package dev.draftmate;
import java.awt.image.BufferedImage; import java.io.File; import java.nio.file.*; import java.util.*; import javax.imageio.ImageIO;
public class TestVision {
  static int[] px(BufferedImage b){return b.getRGB(0,0,b.getWidth(),b.getHeight(),null,0,b.getWidth());}
  static java.util.stream.Stream<File> Stream_(File[] f,boolean p){return p?Arrays.stream(f).parallel():Arrays.stream(f);}
  public static void main(String[] a) throws Exception {
    Path A=Paths.get(a[0]); String js=new String(Files.readAllBytes(A.resolve("data/heroes.json")));
    String[] idl=new String(Files.readAllBytes(A.resolve("vision/ids.txt"))).trim().split("\n"); int[] ids=new int[idl.length]; String[] nm=new String[idl.length];
    for(int i=0;i<ids.length;i++){ids[i]=Integer.parseInt(idl[i]); java.util.regex.Matcher m=java.util.regex.Pattern.compile("\"id\":\\s*"+ids[i]+",\\s*\"name\":\\s*\"([^\"]+)\"").matcher(js); m.find(); nm[i]=m.group(1);}
    File sheet=A.resolve("vision/heroes.png").toFile(); if(!sheet.exists()) sheet=A.resolve("vision/heroes.jpg").toFile();
    long t0=System.nanoTime();
    Vision v=new Vision(Files.readAllBytes(A.resolve("vision/det.onnx")),Files.readAllBytes(A.resolve("vision/rec.onnx")),new String(Files.readAllBytes(A.resolve("vision/chars.txt")),"UTF-8"),ids,nm,px(ImageIO.read(sheet)),px(ImageIO.read(A.resolve("vision/items.jpg").toFile())),new String(Files.readAllBytes(A.resolve("vision/items.txt"))).trim().split("\\s+"));
    System.err.println("init ms "+(System.nanoTime()-t0)/1000000);
    boolean dump=a.length>2; Vision.Portraits P=dump?new Vision.Portraits(px(ImageIO.read(sheet)),ids.length):null;
    File[] fs=new File(a[1]).listFiles(); Arrays.sort(fs);
    final Vision V=v; final String only=a.length>3?a[3]:""; Stream_(fs,dump).forEach(f->{ try { if(f.getName().endsWith(".png")){ BufferedImage b=ImageIO.read(f); int w=b.getWidth(),h=b.getHeight(); int[] p=px(b); String n=f.getName().replace(".png","");
      if(System.getProperty("pre")!=null&&!n.startsWith(System.getProperty("pre")))return; if(dump){ if(n.startsWith("load"))return; for(int s=0;s<5;s++) for(int r=0;r<2;r++){float[] i=new float[3];P.best(p,w,h,r==1,s,i);System.out.println(n+" "+(r==1?"f":"a")+" "+s+" "+i[0]+" "+i[1]+" "+(ids[(int)i[2]]));} }
      else { long t=System.nanoTime(); if(System.getProperty("txt")!=null){for(Vision.Text q:V.read(p,w,h)) System.out.println("  "+n+" ["+q.s+"] "+(int)q.x+","+(int)q.y+" h"+(int)q.h+" "+(V.hero(q.s)>=0));return;} V.nick=System.getProperty("nick",""); Vision.Result r=V.scan(p,w,h,true); System.out.println(n+" "+r.phase+" "+Arrays.toString(r.allies).replace(" ","")+" "+Arrays.toString(r.foes).replace(" ","")+" me="+r.me+" ["+r.nick+"] "+(r.phase>2?r.foeItems+" own="+r.own+" build="+r.build+" ":"")+(System.nanoTime()-t)/1000000); } } } catch(Exception e){e.printStackTrace();} });
  }
}
