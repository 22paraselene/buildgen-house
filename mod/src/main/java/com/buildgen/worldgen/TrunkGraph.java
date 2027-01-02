package com.buildgen.worldgen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Deterministic seeded main-road skeleton: jittered Voronoi boundaries with the
 * two low-frequency shear perturbations from the calibrated C scheme.
 */
final class TrunkGraph {
    // Equivalent 1000-tier spacing from the archived C calibration (net.py/generate.py).
    private static final double SCALE=1028.75;
    private static final double BOUND=2*SCALE;

    record Point(int x,int z) implements Comparable<Point> {
        @Override public int compareTo(Point other){
            int xOrder=Integer.compare(x,other.x);
            return xOrder!=0?xOrder:Integer.compare(z,other.z);
        }
    }

    record Edge(Point a,Point b) implements Comparable<Edge> {
        Edge {
            Objects.requireNonNull(a,"a");
            Objects.requireNonNull(b,"b");
            if(b.compareTo(a)<0){Point swap=a;a=b;b=swap;}
        }
        @Override public int compareTo(Edge other){
            int aOrder=a.compareTo(other.a);
            return aOrder!=0?aOrder:b.compareTo(other.b);
        }
    }

    private TrunkGraph(){}

    /**
     * Returns unique straight skeleton edges whose endpoint bounding box
     * intersects the inclusive block-coordinate query window.
     */
    static List<Edge> near(long seed,int x,int z,int radius){
        if(radius<0)throw new IllegalArgumentException("radius must be non-negative");
        long minX=(long)x-radius,maxX=(long)x+radius;
        long minZ=(long)z-radius,maxZ=(long)z+radius;
        // A cell vertex lies within 2 scales of its jittered site; warp adds < 0.18 scale.
        int cellMinX=(int)Math.floor((double)minX/SCALE)-4;
        int cellMaxX=(int)Math.ceil((double)maxX/SCALE)+4;
        int cellMinZ=(int)Math.floor((double)minZ/SCALE)-4;
        int cellMaxZ=(int)Math.ceil((double)maxZ/SCALE)+4;
        Set<Edge> unique=new HashSet<>();
        for(int i=cellMinX;i<=cellMaxX;i++)for(int j=cellMinZ;j<=cellMaxZ;j++){
            double[] base=site(i,j,seed);
            double siteX=base[0],siteZ=base[1];
            List<double[]> polygon=new ArrayList<>(8);
            polygon.add(new double[]{-BOUND,-BOUND});
            polygon.add(new double[]{BOUND,-BOUND});
            polygon.add(new double[]{BOUND,BOUND});
            polygon.add(new double[]{-BOUND,BOUND});
            for(int di=-3;di<=3;di++)for(int dj=-3;dj<=3;dj++){
                if(di==0&&dj==0)continue;
                double[] neighbor=site(i+di,j+dj,seed);
                double u=neighbor[0]-siteX,v=neighbor[1]-siteZ;
                double t=(u*u+v*v)/2;
                List<double[]> clipped=new ArrayList<>(polygon.size()+2);
                int size=polygon.size();
                for(int k=0;k<size;k++){
                    double[] p=polygon.get(k),q=polygon.get((k+1)%size);
                    double f=p[0]*u+p[1]*v-t,g=q[0]*u+q[1]*v-t;
                    if(f<=0)clipped.add(p);
                    if((f<=0)!=(g<=0)){
                        double ratio=f/(f-g);
                        clipped.add(new double[]{p[0]+(q[0]-p[0])*ratio,p[1]+(q[1]-p[1])*ratio});
                    }
                }
                polygon=clipped;
                if(polygon.isEmpty())break;
            }
            if(polygon.size()<2)continue;
            int size=polygon.size();
            for(int k=0;k<size;k++){
                double[] p=polygon.get(k),q=polygon.get((k+1)%size);
                if(!lexLess(p,q))continue;
                double rawAx=siteX+p[0],rawAz=siteZ+p[1];
                double rawBx=siteX+q[0],rawBz=siteZ+q[1];
                double warpedAx=warpX(rawAx,rawAz,seed);
                double warpedAz=warpZ(warpedAx,rawAz,seed);
                double warpedBx=warpX(rawBx,rawBz,seed);
                double warpedBz=warpZ(warpedBx,rawBz,seed);
                Point a=new Point(block(warpedAx),block(warpedAz));
                Point b=new Point(block(warpedBx),block(warpedBz));
                if(a.equals(b))continue;
                Edge edge=new Edge(a,b);
                if(intersects(edge,minX,maxX,minZ,maxZ))unique.add(edge);
            }
        }
        List<Edge> result=new ArrayList<>(unique);
        result.sort(Comparator.naturalOrder());
        return List.copyOf(result);
    }

    private static int block(double coordinate){
        return (int)Math.round(coordinate);
    }

    private static boolean lexLess(double[] p,double[] q){
        return p[0]<q[0]||p[0]==q[0]&&p[1]<q[1];
    }

    private static boolean intersects(Edge edge,long minX,long maxX,long minZ,long maxZ){
        long edgeMinX=Math.min(edge.a().x(),edge.b().x()),edgeMaxX=Math.max(edge.a().x(),edge.b().x());
        long edgeMinZ=Math.min(edge.a().z(),edge.b().z()),edgeMaxZ=Math.max(edge.a().z(),edge.b().z());
        return edgeMaxX>=minX&&edgeMinX<=maxX&&edgeMaxZ>=minZ&&edgeMinZ<=maxZ;
    }

    private static double[] site(int i,int j,long seed){
        double x=SCALE*(i+.1+.8*hash(i,j,seed));
        double z=SCALE*(j+.1+.8*hash(i,j,seed+7919L));
        return new double[]{x,z};
    }

    private static double hash(long i,long j,long seed){
        long n=i*1376312589L+j*2654435761L+seed;
        n=(n^(n>>>30))*0xbf58476d1ce4e5b9L;
        n=(n^(n>>>27))*0x94d049bb133111ebL;
        long mixed=n^(n>>>31);
        return ((mixed>>>32)*0x1.0p32+(mixed&0xffffffffL))*0x1.0p-64;
    }

    private static double warpX(double x,double z,long seed){
        double phaseA=Math.floorMod(seed,237L),phaseB=Math.floorMod(seed,173L);
        return x+.135*SCALE*Math.sin(z*3.3/SCALE+phaseA)
                +.042*SCALE*Math.sin(z*6.2/SCALE+phaseB);
    }

    private static double warpZ(double warpedX,double z,long seed){
        double phaseA=Math.floorMod(seed,113L),phaseB=Math.floorMod(seed,69L);
        return z+.136*SCALE*Math.sin(warpedX*2.8/SCALE+phaseA)
                +.033*SCALE*Math.sin(warpedX*6.8/SCALE+phaseB);
    }
}