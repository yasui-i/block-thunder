package net.block_thunder.missile;

/** Digitised game UI points. The abscissa is horizontal blocks or game seconds.
 * Shape-preserving interpolation keeps a shallow crest from overshooting. */
final class CalculatorPlot {
    private final double[] x,y,slope;

    CalculatorPlot(double... pairs) {
        int n=pairs.length/2;
        if(n<2 || pairs.length%2!=0)throw new IllegalArgumentException("plot length");
        x=new double[n];y=new double[n];slope=new double[n];
        for(int i=0;i<n;i++) {
            x[i]=pairs[2*i];y[i]=pairs[2*i+1];
            if(i>0 && x[i]<=x[i-1])throw new IllegalArgumentException("plot order");
        }
        slope[0]=rise(1);slope[n-1]=rise(n-1);
        for(int i=1;i<n-1;i++) {
            double a=rise(i),b=rise(i+1);
            if(a*b>0)slope[i]=2*a*b/(a+b);
        }
    }
    private double rise(int i) { return (y[i]-y[i-1])/(x[i]-x[i-1]); }
    double at(double t) {
        int a=0,b=x.length-1;
        if(t<=x[a])return y[a];
        if(t>=x[b])return y[b];
        while(a+1<b) {
            int m=(a+b)>>>1;
            if(x[m]<=t)a=m;else b=m;
        }
        double width=x[b]-x[a],u=(t-x[a])/width;
        return y[a]+u*u*(3-2*u)*(y[b]-y[a])
            +width*u*(1-u)*((1-u)*slope[a]-u*slope[b]);
    }
}
