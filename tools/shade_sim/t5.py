from run import *
import os
from PIL import Image
rows=[];os.environ['MARGIN']='1'
def sharp(f): return max(np.abs(np.diff(f,axis=0)).max(),np.abs(np.diff(f,axis=1)).max())
poses=((0,0,0),(0,15,0),(1,20,15),(0,-5,0),(1,170,10),(0,44,5),(1,89,0))
base=film(2,8,-3,0,0,.1,1,0)[0]; os.environ['FLAT']='1'; fl=film(2,8,-3,0,0,.1,1,0)[0]; print('level ship, flat map minus volume: worst %.3f levels'%np.abs(base-fl).max())
for name,flat,r,p in (('volume',0,8,-3),('flat map, 64 rays, cube',1,8,-3),('flat, 64, square',1,8,-2),('flat, 144, cube',1,12,-3)):
    if flat: os.environ['FLAT']='1'
    else: os.environ.pop('FLAT',None)
    out=[]
    for ax,a0,o in poses:
        im=film(2,r,p,ax,a0,.1,12,o); out.append('%s sharp %.2f'%(score(im).split('worst')[0].replace('jerk: mean ','').replace('99.9% ',''),sharp(im[0])))
        if p==-3 and r==8 and (ax,a0) in((0,0),(0,15),(1,20),(1,170)): rows.append(255-im[0]/15*400)
    print('%-26s'%name,' | '.join(out))
n=4; Image.fromarray(np.clip(np.vstack([np.hstack(rows[i*n:(i+1)*n]) for i in range(2)]),0,255).astype('uint8')).resize((1600,800)).save('m.png')
