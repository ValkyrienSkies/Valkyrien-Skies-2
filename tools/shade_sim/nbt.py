import gzip,struct,sys
d=open('../ship.nbt','rb').read(); d=gzip.decompress(d) if d[:2]==b'\x1f\x8b' else d
p=0
def rd(f):
    global p
    v=struct.unpack_from('>'+f,d,p)[0]; p+=struct.calcsize('>'+f); return v
def st():
    global p
    n=rd('H'); s=d[p:p+n].decode(); p+=n; return s
def pay(t):
    if t==1: return rd('b')
    if t==2: return rd('h')
    if t==3: return rd('i')
    if t==4: return rd('q')
    if t==5: return rd('f')
    if t==6: return rd('d')
    if t==7: return [rd('b') for _ in range(rd('i'))]
    if t==8: return st()
    if t==9:
        k=rd('b'); return [pay(k) for _ in range(rd('i'))]
    if t==10:
        o={}
        while True:
            k=rd('b')
            if k==0: return o
            n=st(); o[n]=pay(k)
    if t==11: return [rd('i') for _ in range(rd('i'))]
    if t==12: return [rd('q') for _ in range(rd('i'))]
rd('b'); st(); r=pay(10)
X,Y,Z=r['size']; pal=r['palette']; print(X,Y,Z)
full={'purpur_block','purpur_pillar','end_stone_bricks','obsidian'}
f=bytearray(X*Y*Z)
E,W,U,D,S,N=1,2,4,8,16,32; dirs=dict(east=E,west=W,up=U,down=D,south=S,north=N)
names={}
for b in r['blocks']:
    s=pal[b['state']]; n=s['Name'].split(':')[1]; q=s.get('Properties',{}); names[n]=names.get(n,0)+1
    v=0
    if n in full: v=127
    elif n.endswith('_slab'): v={'bottom':D,'top':U,'double':127}[q['type']]
    elif n.endswith('_stairs'): v=(D if q['half']=='bottom' else U)|dirs[q['facing']]
    x,y,z=b['pos']; f[x+X*(z+Z*y)]=v
print(names); open('ship.vox','wb').write(struct.pack('<3i',X,Y,Z)+bytes(f))
