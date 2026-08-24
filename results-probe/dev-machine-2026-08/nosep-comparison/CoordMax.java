import iuaunosp.index.PositionDictionary;
import iuaunosp.instrument.Counters;
import iuaunosp.model.*;
import iuaunosp.occurrence.OccurrenceEnumerator;
import java.util.*;

/** Cuc dai luc luong duoi DINH NGHIA CUA HO: moi toa do j, cac t_j doi mot khac nhau. */
public class CoordMax {
  static int best;
  static void search(List<Occurrence> occ,int idx,int chosen,int[][] used,int m){
    if(chosen+ (occ.size()-idx) <= best) return;
    if(idx==occ.size()){ best=Math.max(best,chosen); return; }
    Occurrence o=occ.get(idx);
    boolean ok=true;
    for(int j=0;j<m;j++) if(used[j][o.positions()[j]]>0){ ok=false; break; }
    if(ok){
      for(int j=0;j<m;j++) used[j][o.positions()[j]]++;
      search(occ,idx+1,chosen+1,used,m);
      for(int j=0;j<m;j++) used[j][o.positions()[j]]--;
    }
    search(occ,idx+1,chosen,used,m);
  }
  static int maxCoordinateDistinct(List<Occurrence> occ,int m,int L){
    best=0; search(occ,0,0,new int[m][L+1],m); return best;
  }
  public static void main(String[] a){
    Scanner sc=new Scanner(System.in);
    while(sc.hasNext()){
      String seq=sc.next(), pat=sc.next();
      int gmin=sc.nextInt(),gmax=sc.nextInt(),lmin=sc.nextInt(),lmax=sc.nextInt();
      sc.next(); sc.nextInt(); sc.nextInt(); sc.nextInt();   // setting, max, greedy, nocc
      int L=seq.length(); int[] it=new int[L]; double[] q=new double[L];
      for(int i=0;i<L;i++){ it[i]=seq.charAt(i)-'a'+1; q[i]=1.0; }
      int m=pat.length(); int[] p=new int[m];
      for(int j=0;j<m;j++) p[j]=pat.charAt(j)-'a'+1;
      var s=new QSequence(0,it,q);
      Map<Integer,Double> u=new HashMap<>();
      for(int x=1;x<=26;x++) u.put(x,1.0);
      var db=new QDatabase("t",List.of(s),u);
      var occ=new OccurrenceEnumerator(PositionDictionary.build(db),
                 new Constraints(gmin,gmax,lmin,lmax),true,new Counters()).enumerate(new Pattern(p),s);
      System.out.println(maxCoordinateDistinct(occ,m,L));
    }
  }
}
