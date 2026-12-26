import subprocess,numpy as np,sys,time
def film(mode,rays,sm,axis,a0,da,n,other=0,exe='./sim'):
    d=subprocess.run([exe,*map(str,(mode,rays,sm,axis,a0,da,n,other))],capture_output=True).stdout; w,h=np.frombuffer(d[:8],np.int32); return np.frombuffer(d[8:],np.float32).reshape(-1,h,w)
def score(im):
    j=np.abs(np.diff(im,2,axis=0)); return 'jerk: mean %.4f  99.9%% %.3f  worst %.2f   frames over .5 level: %.0f px'%(j[im[1:-1]>0].mean() if (im>0).any() else 0,np.percentile(j,99.9),j.max(),(j>.5).sum()/len(j))
if __name__=='__main__':
    for name,m,r,s in(('user build: 16 rays, .75',0,4,.75),('new: 64 rays, .5, sides',1,8,.5),('256 rays',1,16,.5)):
        for ax,a0,o in((0,10,5),(1,-12,8)):
            t=time.time(); print(name,'axis',ax,score(film(m,r,s,ax,a0,.1,40,o)),'%.1fs'%(time.time()-t))
