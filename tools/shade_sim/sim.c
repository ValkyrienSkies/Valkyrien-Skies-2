// The compute shaders' shade of one ship, and what a floor below it shows, for a row of tilts. sim MODE RAYS SMOOTH0
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
typedef struct{double v[3];}V;
static int S[3],B[3]; static unsigned char*vox; static double*L,*L2,*K; static double up[3]; static int M_=1;static int MODE=1,RAYS=8; static double SM0=.5;
static int bi(int x,int y,int z){return x+B[0]*(z+B[2]*y);}
static int blk(const int*c){int x=c[0]-M_,y=c[1]-M_,z=c[2]-M_; if(x<0||y<0||z<0||x>=S[0]||y>=S[1]||z>=S[2])return 0; return vox[x+S[0]*(z+S[2]*y)];}
static int fb(int a,int d){return 1<<(a*2+(d>0?0:1));}
static int clr(double*f0){double f[3]={f0[0],f0[1],f0[2]},u[3];int c[3],d[3];double pc[3],nx[3];
 for(int a=0;a<3;a++)u[a]=fabs(up[a])<1e-7?1e-7:up[a];
 int out=0;for(int a=0;a<3;a++)if(f[a]<0||f[a]>=B[a])out=1;
 if(out){double en=-1e30,le=1e30;for(int a=0;a<3;a++){double p=-f[a]/u[a],q=(B[a]-f[a])/u[a];double mn=fmin(p,q),mx=fmax(p,q);en=fmax(en,mn);le=fmin(le,mx);} if(en<0||en>=le)return 1; for(int a=0;a<3;a++){f[a]+=u[a]*en; if(f[a]<1e-4)f[a]=1e-4; if(f[a]>B[a]-1e-4)f[a]=B[a]-1e-4;}}
 for(int a=0;a<3;a++){c[a]=(int)floor(f[a]);d[a]=u[a]>0?1:-1;pc[a]=fabs(1/u[a]);nx[a]=(c[a]+(d[a]>0?1:0)-f[a])/u[a];}
 int b=blk(c);
 for(int i=0;i<B[0]+B[1]+B[2];i++){int a=nx[0]<nx[1]?(nx[0]<nx[2]?0:2):(nx[1]<nx[2]?1:2);c[a]+=d[a];nx[a]+=pc[a];
  if(b&fb(a,d[a]))return 0; if(c[a]<0||c[a]>=B[a])return 1; b=blk(c); if(b&fb(a,-d[a]))return 0;}
 return 1;}
static double sstep(double a,double b,double x){x=(x-a)/(b-a);x=x<0?0:x>1?1:x;return x*x*(3-2*x);}
static double dirl(double*c,int U){int A=(U+1)%3,C=(U+2)%3;double p[3];int n=0;
 double closed;
 if(MODE>=1&&MODE!=3){memcpy(p,c,24);n=clr(p);for(int k=0;k<4;k++){memcpy(p,c,24);p[A]+=((k&1)-.5)*.96;p[C]+=((k>>1)-.5)*.96;n+=clr(p);} if(n==0||n==5){closed=n?0:1;goto done;}}
 n=0;for(int i=0;i<RAYS;i++)for(int j=0;j<RAYS;j++){memcpy(p,c,24);if(MODE>=2){int k=i*RAYS+j;p[A]+=(k+.5)/(RAYS*RAYS)-.5;double g=(k+.5)*0.6180339887498949;p[C]+=g-floor(g)-.5;}else{p[A]+=(i+.5)/RAYS-.5;p[C]+=(j+.5)/RAYS-.5;}n+=clr(p);} closed=1-(double)n/(RAYS*RAYS);
 done:return fmax(0,240-16*(closed+14*(SM0<0?pow(closed,-SM0):sstep(SM0,1,closed))));}
static void build(void){int U=fabs(up[0])>fabs(up[1])&&fabs(up[0])>fabs(up[2])?0:fabs(up[1])>=fabs(up[2])?1:2;
 #pragma omp parallel for collapse(2) schedule(dynamic,16)
 for(int y=0;y<B[1];y++)for(int z=0;z<B[2];z++)for(int x=0;x<B[0];x++){int c[3]={x,y,z},i=bi(x,y,z);if(blk(c)&64){L[i]=-1;continue;}
  double p[3]={x+.5,y+.5,z+.5};double v;if(fabs(up[U])>.999999)v=clr(p)?240:0;else{v=dirl(p,U);
   if(MODE>=1)for(int a=0;a<3;a++){int sd=c[a]==0?-1:c[a]==B[a]-1?1:0;if(!sd)continue;double q[3]={p[0],p[1],p[2]};for(int k=1;k<15&&v<240-16*k;k++){q[a]+=sd;double w=dirl(q,U)-16*k;if(w>v)v=w;}}}
  L[i]=v;}
 for(int it=0;it<14;it++){
  #pragma omp parallel for
  for(int y=0;y<B[1];y++)for(int z=0;z<B[2];z++)for(int x=0;x<B[0];x++){int c[3]={x,y,z},i=bi(x,y,z);double v=L[i];if(v>=0){int b=blk(c);int st[3]={1,B[0]*B[2],B[0]};
   for(int a=0;a<3;a++)for(int s=-1;s<=1;s+=2){int q=c[a]+s;if(q<0||q>=B[a])continue;double n=L[i+s*st[a]];if(n<0||n<=v+16||(b&fb(a,s)))continue;int f[3]={x,y,z};f[a]=q;if(!(blk(f)&fb(a,-s)))v=n-16;}}
   L2[i]=v;}
  double*t=L;L=L2;L2=t;}
 #pragma omp parallel for
 for(int y=0;y<=B[1];y++)for(int z=0;z<=B[2];z++)for(int x=0;x<=B[0];x++){double s=0;int n=0;for(int k=0;k<8;k++){int a=x-(k&1),b=y-((k>>1)&1),c=z-(k>>2);if(a<0||b<0||c<0||a>=B[0]||b>=B[1]||c>=B[2])continue;double v=L[bi(a,b,c)];if(v<0)continue;s+=240-v;n++;}K[x+(B[0]+1)*(z+(B[2]+1)*y)]=n?s/n:-1;}
}
static double look(double*p){double u[3];for(int a=0;a<3;a++)u[a]=fabs(up[a])<1e-7?1e-7:up[a];double en=-1e30,le=1e30;for(int a=0;a<3;a++){double x=-p[a]/u[a],q=(B[a]-p[a])/u[a];en=fmax(en,fmin(x,q));le=fmin(le,fmax(x,q));}
 int in=1;for(int a=0;a<3;a++)if(p[a]<0||p[a]>B[a])in=0; double q[3]={p[0],p[1],p[2]};if(!in){if(en<0||en>=le)return 0;for(int a=0;a<3;a++){q[a]+=u[a]*en;q[a]=q[a]<0?0:q[a]>B[a]?B[a]:q[a];}}
 int c[3];double f[3];for(int a=0;a<3;a++){c[a]=(int)q[a];if(c[a]>B[a]-1)c[a]=B[a]-1;f[a]=q[a]-c[a];}
 double A=0,W=0;for(int k=0;k<8;k++){double w=((k&1)?f[0]:1-f[0])*((k&2)?f[1]:1-f[1])*((k&4)?f[2]:1-f[2]);double v=K[c[0]+(k&1)+(B[0]+1)*(c[2]+(k>>2)+(B[2]+1)*(c[1]+((k>>1)&1)))];if(v>=0){A+=w*v;W+=w;}}
 return W>0?A/W/16:15;}
static double e1[3],e2[3];static int F2,FW,FH;static double*P,*P2,*PK;
static double dot(double*a,double*b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
static void flat(void){ // the axis of the ship least along up gives the first direction
 int U=fabs(up[0])>fabs(up[1])&&fabs(up[0])>fabs(up[2])?0:fabs(up[1])>=fabs(up[2])?1:2;int A=(U+1)%3,C=(U+2)%3;
 double x[3]={0,0,0},y[3]={0,0,0};x[A]=1;y[C]=1;double dx=dot(x,up),dy=dot(y,up);for(int a=0;a<3;a++){x[a]-=dx*up[a];y[a]-=dy*up[a];}
 double l=sqrt(dot(x,x));for(int a=0;a<3;a++)x[a]/=l;l=sqrt(dot(y,y));for(int a=0;a<3;a++)y[a]/=l;
 // evened out between the two, so that neither axis is favoured, then square to one another
 double p[3],m[3];for(int a=0;a<3;a++){p[a]=x[a]+y[a];m[a]=x[a]-y[a];}l=sqrt(dot(p,p));for(int a=0;a<3;a++)p[a]/=l;l=sqrt(dot(m,m));for(int a=0;a<3;a++)m[a]/=l;
 for(int a=0;a<3;a++){e1[a]=(p[a]+m[a])*M_SQRT1_2;e2[a]=(p[a]-m[a])*M_SQRT1_2;}
 double h1=0,h2=0,h=0;for(int a=0;a<3;a++){h1+=fabs(e1[a])*B[a]/2.;h2+=fabs(e2[a])*B[a]/2.;h+=fabs(up[a])*B[a]/2.;}
 // same parity as the box, so that a level ship's cells are its own
 FW=B[A]+2*(int)ceil(fmax(0,h1-B[A]/2.-1e-6));FH=B[C]+2*(int)ceil(fmax(0,h2-B[C]/2.-1e-6));
 free(P);free(P2);free(PK);P=malloc(FW*FH*8);P2=malloc(FW*FH*8);PK=malloc((FW+1)*(FH+1)*8);
 #pragma omp parallel for collapse(2) schedule(dynamic,16)
 for(int j=0;j<FH;j++)for(int i=0;i<FW;i++){int R=RAYS*RAYS,n=0;for(int k=0;k<R;k++){double g=(k+.5)*0.6180339887498949;double u=i-FW/2.+(k+.5)/R,w=j-FH/2.+g-floor(g);double q[3];for(int a=0;a<3;a++)q[a]=B[a]/2.+e1[a]*u+e2[a]*w-up[a]*(h+1);n+=clr(q);}
  double c=1-(double)n/R;P[j*FW+i]=fmax(0,240-16*(c+14*(SM0<0?pow(c,-SM0):sstep(SM0,1,c))));}
 for(int it=0;it<14;it++){for(int j=0;j<FH;j++)for(int i=0;i<FW;i++){double z=P[j*FW+i];if(i)z=fmax(z,P[j*FW+i-1]-16);if(j)z=fmax(z,P[(j-1)*FW+i]-16);if(i<FW-1)z=fmax(z,P[j*FW+i+1]-16);if(j<FH-1)z=fmax(z,P[(j+1)*FW+i]-16);P2[j*FW+i]=z;}double*t=P;P=P2;P2=t;}
 for(int j=0;j<=FH;j++)for(int i=0;i<=FW;i++){double z=0;for(int k=0;k<4;k++){int a=i-(k&1),b=j-(k>>1);z+=a<0||b<0||a>=FW||b>=FH?0:240-P[b*FW+a];}PK[j*(FW+1)+i]=z/4;}
}
static double look2(double*p){double q[3];for(int a=0;a<3;a++)q[a]=p[a]-B[a]/2.;double u=dot(q,e1)+FW/2.,w=dot(q,e2)+FH/2.;if(u<0||w<0||u>=FW||w>=FH)return 0;int i=u,j=w;u-=i;w-=j;double*k=PK+j*(FW+1)+i;return ((k[0]*(1-u)+k[1]*u)*(1-w)+(k[FW+1]*(1-u)+k[FW+2]*u)*w)/16;}
int main(int n,char**v){F2=getenv("FLAT")!=0;MODE=atoi(v[1]);if(getenv("MARGIN"))M_=atoi(getenv("MARGIN"));RAYS=atoi(v[2]);SM0=atof(v[3]);int axis=atoi(v[4]);double a0=atof(v[5]),da=atof(v[6]);int steps=atoi(v[7]);
 FILE*f=fopen("ship.vox","rb");fread(S,4,3,f);vox=malloc(S[0]*S[1]*S[2]);fread(vox,1,S[0]*S[1]*S[2],f);fclose(f);for(int a=0;a<3;a++)B[a]=S[a]+2*M_;int N=B[0]*B[1]*B[2];L=malloc(N*8);L2=malloc(N*8);K=malloc((B[0]+1)*(B[1]+1)*(B[2]+1)*8);
 const int W=240,H=240;float*img=malloc(W*H*4);fwrite(&W,4,1,stdout);fwrite(&H,4,1,stdout);
 for(int s=0;s<steps;s++){double t=(a0+da*s)*M_PI/180,c=cos(t),q=sin(t);double r2=atof(n>8?v[8]:"0")*M_PI/180;
  // ship to world: about x (0) or z (1), after a fixed turn about the other
  double Rx[9]={1,0,0,0,c,-q,0,q,c},Rz[9]={c,-q,0,q,c,0,0,0,1},c2=cos(r2),q2=sin(r2),Sx[9]={1,0,0,0,c2,-q2,0,q2,c2},Sz[9]={c2,-q2,0,q2,c2,0,0,0,1};double*M1=axis==0?Rx:Rz,*M2=axis==0?Sz:Sx,M[9];
  for(int i=0;i<3;i++)for(int j=0;j<3;j++){M[i*3+j]=0;for(int k=0;k<3;k++)M[i*3+j]+=M1[i*3+k]*M2[k*3+j];}
  for(int a=0;a<3;a++)up[a]=M[3+a];if(F2)flat();else build();
  #pragma omp parallel for
  for(int y=0;y<H;y++)for(int x=0;x<W;x++){double w[3]={(x-W/2)*.2,-40,(y-H/2)*.2},p[3];for(int a=0;a<3;a++)p[a]=M[a]*w[0]+M[3+a]*w[1]+M[6+a]*w[2]+B[a]/2.0;img[y*W+x]=F2?look2(p):look(p);}
  fwrite(img,4,W*H,stdout);}
}
