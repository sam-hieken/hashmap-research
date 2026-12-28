package proto;
import org.openjdk.jol.info.GraphLayout; import java.util.*;
/** Bytes per map without keys and values (one Integer object serves as every value; keys are subtracted), measured with JOL.
 *  Maps grow from empty. "peak" sizes are just before a resize, "low" just after. usage: Footprint   (try -XX:+UseCompactObjectHeaders, -Xmx40g) */
public class Footprint {
  static long bytes(boolean jdk,int n,int cap){ Map<Object,Object> m=jdk?(cap<0?new HashMap<>():new HashMap<>(cap)):(cap<0?new research.HashMap<>():new research.HashMap<>(cap)); Object v=new Object(); Object[] ks=new Object[n+1]; ks[n]=v;
    for(int i=0;i<n;i++) m.put(ks[i]=new Integer(i*0x2545F491+77),v); long all=GraphLayout.parseInstance(m).totalSize(); return n==0?all:all-GraphLayout.parseInstance((Object[])ks).totalSize(); }
  public static void main(String[] a){ System.out.println("| entries | HashMap | new | ratio | HashMap B/entry | new B/entry |\n|---:|---:|---:|---:|---:|---:|");
    for(int n:new int[]{0,1,2,3,4,5,6,8,10,12,13,16,24,25,48,49,96,100,192,193,384,385,768,769,1000,1536,1537,10000,12288,12289,100000,196608,196609,1000000,1572864,1572865}){ long j=bytes(true,n,-1), w=bytes(false,n,-1); System.out.printf("| %d | %d | %d | %.2f | %s | %s |%n",n,j,w,(double)w/j,n==0?"":String.format("%.1f",(double)j/n),n==0?"":String.format("%.1f",(double)w/n)); }
    System.out.println("\nExplicit capacity, few entries:\n\n| new HashMap(c), entries | HashMap | new | ratio |\n|---:|---:|---:|---:|"); for(int[] x:new int[][]{{1,1},{2,1},{4,1},{4,3},{8,1},{8,6},{16,1},{32,1},{64,1},{1024,1},{1024,100}}){ long j=bytes(true,x[1],x[0]), w=bytes(false,x[1],x[0]); System.out.printf("| %d, %d | %d | %d | %.2f |%n",x[0],x[1],j,w,(double)w/j); } }
}
