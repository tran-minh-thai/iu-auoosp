import iuaunosp.index.PositionDictionary;
import iuaunosp.instrument.Counters;
import iuaunosp.model.*;
import iuaunosp.occurrence.OccurrenceEnumerator;
import iuaunosp.select.*;
import java.util.*;

public class Decomp2 {
  static int bestC; static double bestW;
  // cuc dai luc luong duoi dinh nghia TOA DO
  static void coord(List<Occurrence> o,int i,int c,int[][] u,int m){
    if(c+(o.size()-i)<=bestC) return;
    if(i==o.size()){ bestC=Math.max(bestC,c); return; }
    var x=o.get(i); boolean ok=true;
    for(int j=0;j<m;j++) if(u[j][x.positions()[j]]>0){ok=false;break;}
    if(ok){ for(int j=0;j<m;j++) u[j][x.positions()[j]]++; coord(o,i+1,c+1,u,m);
            for(int j=0;j<m;j++) u[j][x.positions()[j]]--; }
    coord(o,i+1,c,u,m);
  }
  // duoi dinh nghia VI TRI: cuc dai luc luong, va utility TOT NHAT trong cac tap cuc dai
  static void pos(List<Occurrence> o,int i,int c,double w,Set<Integer> used){
    if(c+(o.size()-i)<bestC) return;
    if(i==o.size()){
      if(c>bestC){ bestC=c; bestW=w; } else if(c==bestC && w>bestW) bestW=w;
      return; }
    var x=o.get(i); boolean ok=true;
    for(int p: x.positions()) if(used.contains(p)){ok=false;break;}
    if(ok){ for(int p: x.positions()) used.add(p);
            pos(o,i+1,c+1,w+x.utility(),used);
            for(int p: x.positions()) used.remove(p); }
    pos(o,i+1,c,w,used);
  }
  public static void main(String[] a){
    int[][] cfg={{0,2,2,8,2},{0,2,3,8,3},{0,2,4,10,4},{0,5,3,12,3}};
    String[] nm={"m2-g02-s28","m3-g02-s38","m4-g02-s410","m3-g05-s312"};
    var rnd=new Random(777L);
    System.out.printf("%-14s%9s%22s%26s%n","cau hinh","the hien",
      "BUOC DINH NGHIA (dem)","BUOC TRONG SO (utility)");
    System.out.printf("%-14s%9s%11s%11s%13s%13s%n","","","ho","ta","theo dem","toi uu");
    for(int c=0;c<cfg.length;c++){
      int[] f=cfg[c]; var cons=new Constraints(f[0],f[1],f[2],f[3]); int m=f[4];
      long sc=0, sp=0; double wCount=0, wOpt=0; int n=0, mism=0, cardMism=0;
      var dp=new WmnosWindowDP(cons);
      for(int t=0;t<300000 && n<1500;t++){
        int L=5+rnd.nextInt(10); int[] it=new int[L]; double[] q=new double[L];
        for(int i=0;i<L;i++){ it[i]=1+rnd.nextInt(2); q[i]=1+rnd.nextInt(9); }
        int[] p=new int[m]; for(int j=0;j<m;j++) p[j]=1+rnd.nextInt(2);
        var s=new QSequence(0,it,q);
        var db=new QDatabase("t",List.of(s),Map.of(1,1.0,2,1.0));
        var occ=new OccurrenceEnumerator(PositionDictionary.build(db),cons,true,new Counters())
                  .enumerate(new Pattern(p),s);
        if(occ.isEmpty()||occ.size()>16) continue;
        n++;
        bestC=0; coord(occ,0,0,new int[m][L+1],m); sc+=bestC;
        bestC=0; bestW=0; pos(occ,0,0,0.0,new HashSet<>()); int sp0=bestC; sp+=bestC; wCount+=bestW;
        double opt=dp.select(occ,false).totalUtility();
        wOpt+=opt;
        if(Math.abs(opt-bestW)>1e-9) mism++;
        if(bestC!=sp0) cardMism+=0;
      }
      System.out.printf("%-14s%9d%11.3f%11.3f%13.2f%13.2f   → định nghĩa %.1f%%, trọng số %.1f%%%n",
        nm[c],n,(double)sc/n,(double)sp/n,wCount/n,wOpt/n,
        100.0*(sc-sp)/sc, 100.0*(wOpt-wCount)/wOpt);
      System.out.printf("                 → thể hiện có utility tối ưu KHÁC tập cực đại lực lượng tốt nhất: %d/%d%n", mism, n);
    }
  }
}
