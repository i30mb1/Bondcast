# Рог для rage.js: horn.glb из Tripo -> лёгкая сетка на новой оси и две картинки: цвет с тенями, рельеф с блеском.
# blender -b --factory-startup -P lab/faces/horn/bake.py -- lab/faces/horn/horn.glb lab/faces/build/horn
# Потом node lab/faces/shader/horn.mjs — он сожмёт это для телефона.
import bpy,sys,os,time,numpy as np
from mathutils import Vector
a=sys.argv[sys.argv.index('--')+1:]; src,out=os.path.abspath(a[0]),os.path.abspath(a[1]); os.makedirs(out,exist_ok=True); SIZE=1024; TRIS=5000; t0=time.time()
bpy.ops.wm.read_factory_settings(use_empty=True); bpy.ops.import_scene.gltf(filepath=src)
hi=[x for x in bpy.data.objects if x.type=='MESH'][0]; s=bpy.context.scene
bpy.context.view_layer.objects.active=hi; hi.select_set(True)
imgs={i.name:i for i in bpy.data.images}; print(list(imgs))
# ---- тени в трещинах: печём на саму модель по её же развёртке
s.render.engine='CYCLES'; s.cycles.samples=48; s.render.bake.margin=8
try:
    p=bpy.context.preferences.addons['cycles'].preferences; p.compute_device_type='OPTIX'; p.get_devices(); [setattr(d,'use',True) for d in p.devices]; s.cycles.device='GPU'
except Exception as e: print('без видеокарты',e)
w=bpy.data.worlds.new('w'); s.world=w; w.light_settings.distance=.05
mat=hi.data.materials[0]; nt=mat.node_tree; n=nt.nodes.new('ShaderNodeTexImage'); ao=bpy.data.images.new('ao',SIZE,SIZE,float_buffer=False); n.image=ao; nt.nodes.active=n
bpy.ops.object.bake(type='AO'); print('ao',round(time.time()-t0,1))
def px(i,size=SIZE):
    i=i.copy(); i.scale(size,size); d=np.zeros(size*size*4,np.float32); i.pixels.foreach_get(d); return d.reshape(size,size,4)
d=np.zeros(SIZE*SIZE*4,np.float32); ao.pixels.foreach_get(d); A=d.reshape(SIZE,SIZE,4)[...,0]; name=lambda k:[i for q,i in imgs.items() if k in q.lower()][0]
B=px(name('basecolor')); N=px(name('normal')); R=px(name('rm'))
b8=lambda x:(np.clip(x,0,1)*255+.5).astype(np.uint8)
one=np.dstack([b8(B[...,:3]),b8(A)]); two=np.dstack([b8(N[...,0]),b8(N[...,1]),b8(R[...,1]),b8(R[...,2])])
one.tofile(out+'/horn-color.rgba'); two.tofile(out+'/horn-relief.rgba'); print('AO',A.min(),A.mean(),'rough',R[...,1].mean(),'metal',R[...,2].mean(),'base',B[...,:3].mean((0,1)))
# ---- сетка полегче
m=hi.modifiers.new('w','WELD'); m.merge_threshold=1e-5; bpy.ops.object.modifier_apply(modifier='w')
m=hi.modifiers.new('d','DECIMATE'); m.ratio=TRIS/len(hi.data.polygons); m.use_collapse_triangulate=True; bpy.ops.object.modifier_apply(modifier='d')
me=hi.data; me.calc_loop_triangles(); V=np.array([v.co for v in me.vertices]); print('сетка',len(V),len(me.loop_triangles))
# ---- старая ось: точки сечений (см. axis.py), от корня к острию
C=np.array([[.199,.170,.030],[.193,.127,.095],[.182,.054,.197],[.176,.002,.25],[.167,-.037,.302],[.156,-.076,.362],[.143,-.118,.423],[.125,-.146,.497],[.106,-.166,.566],[.079,-.191,.625],[.05,-.197,.689],[.008,-.198,.745],[-.033,-.196,.806],[-.079,-.182,.854],[-.124,-.145,.89],[-.167,-.106,.92],[-.211,-.054,.941],[-.252,.006,.95],[-.284,.065,.944],[-.31,.127,.919],[-.323,.186,.886],[-.326,.237,.841],[-.309,.28,.797],[-.293,.306,.773]])
def curve(P,n=400):
    d=np.r_[0,np.cumsum(np.linalg.norm(np.diff(P,axis=0),axis=1))]; t=np.linspace(0,d[-1],n); Q=np.stack([np.interp(t,d,P[:,k]) for k in range(3)],1)
    for _ in range(300): Q[1:-1]=(Q[:-2]+2*Q[1:-1]+Q[2:])/4
    return Q
def frames(Q,first):
    T=np.gradient(Q,axis=0); T/=np.linalg.norm(T,axis=1)[:,None]; X=np.zeros_like(Q); x=first-T[0]*(first@T[0]); X[0]=x/np.linalg.norm(x)
    for i in range(1,len(Q)): x=X[i-1]-T[i]*(X[i-1]@T[i]); X[i]=x/np.linalg.norm(x)
    return X,np.cross(T,X),T
O=curve(C); L=np.linalg.norm(np.diff(O,axis=0),axis=1).sum()
bend=O[-1]-O[0]-(O[len(O)//2]-O[0])*((O[-1]-O[0])@(O[len(O)//2]-O[0]))/np.sum((O[len(O)//2]-O[0])**2) # куда загнут
X0,Y0,T0=frames(O,bend)
# ---- новая ось: наружу и вверх, остриё внутрь и чуть вперёд. x наружу, y вверх, z к зрителю
n=len(O); u=np.linspace(0,1,n); th=np.radians(np.interp(u,[0,.35,.7,1],[44,38,6,-34])); fw=np.radians(np.interp(u,[0,.25,.55,1],[42,4,-14,22]))
D=np.stack([np.sin(th)*np.cos(fw),np.cos(th)*np.cos(fw),np.sin(fw)],1)
for _ in range(400): D[1:-1]=(D[:-2]+2*D[1:-1]+D[2:])/4
D/=np.linalg.norm(D,axis=1)[:,None]; Qn=np.r_[[[0,0,0]],np.cumsum((D[1:]+D[:-1])/2/(n-1),axis=0)]
X1,Y1,T1=frames(Qn,np.array([-1.,0,0])) # внутренняя сторона изгиба смотрит к голове
# сечение каждой вершины: ближайшая точка оси среди тех, где она лежит поперёк
d=((V[:,None]-O[None])**2).sum(2); al=np.abs(((V[:,None]-O[None])*T0[None]).sum(2)); k=np.argmin(d+al*al*6,1)
off=V-O[k]; ox=(off*X0[k]).sum(1)/L; oy=(off*Y0[k]).sum(1)/L; oz=(off*T0[k]).sum(1)/L
fat=(1.42-.25*u[k]); ox=ox*fat; oy=oy*fat; W=Qn[k]+X1[k]*ox[:,None]+Y1[k]*oy[:,None]+T1[k]*oz[:,None]; along=np.clip(k/(n-1)+oz,-.1,1.02)
me.vertices.foreach_set('co',W.astype(np.float32).ravel()); me.update(); me.shade_smooth()
if (me.attributes.get('custom_normal')): me.attributes.remove(me.attributes['custom_normal'])
me.update(); me.calc_loop_triangles(); UV=me.uv_layers.active.data; seen={}; vs=[]; idx=[]
nr=np.array([v.normal for v in me.vertices])
for t in me.loop_triangles:
    for li in t.loops:
        vi=me.loops[li].vertex_index; q=UV[li].uv; key=(vi,round(q[0],5),round(q[1],5))
        if key not in seen: seen[key]=len(vs); vs.append([*W[vi],*nr[vi],q[0],q[1],along[vi]])
        idx.append(seen[key])
vs=np.array(vs,np.float32); idx=np.array(idx,np.uint16); print('вершин',len(vs),'треугольников',len(idx)//3,'коробка',W.min(0).round(3),W.max(0).round(3))
with open(out+'/horn.bin','wb') as f: f.write(np.array([len(vs),len(idx),SIZE],np.uint32).tobytes()); f.write(vs.tobytes()); f.write(idx.tobytes())
print('толщина у корня',np.hypot(ox,oy)[(along<.12)&(along>.04)].mean().round(3),'остриё',W[np.argmax(along)].round(3),'всего',round(time.time()-t0,1),'с')
