"""An .onnx of the Tiny-voca family -> a short program of Fasih Neural's own operations and the tensors it needs.
Runs on the computer only. Every step is checked afterwards against onnxruntime (check.py)."""
import onnx, numpy as np, re, sys, math, collections
from onnx import numpy_helper as nh, helper

class N:
    __slots__=('op','i','o','a')
    def __init__(s,op,i,o,a=None): s.op,s.i,s.o,s.a=op,list(i),list(o),dict(a or {})
    def __repr__(s): return f"{' '.join(s.o)} = {s.op}({', '.join(s.i)}) {s.a if s.a else ''}"

class Graph:
    def __init__(g,path):
        m=onnx.load(path); g.C={i.name:nh.to_array(i) for i in m.graph.initializer}; g.src=dict(g.C)
        g.inp=[i.name for i in m.graph.input]; g.out=[o.name for o in m.graph.output]; g.n=[]
        for n in m.graph.node:
            a={x.name:helper.get_attribute_value(x) for x in n.attribute}
            a={k:(nh.to_array(v) if isinstance(v,onnx.TensorProto) else v.decode() if isinstance(v,bytes) else list(v) if isinstance(v,(list,tuple)) else v) for k,v in a.items()}
            if n.op_type=='Constant': g.C[n.output[0]]=np.asarray(a.get('value',a.get('value_float',a.get('value_int',a.get('value_ints'))))); continue
            g.n.append(N(n.op_type,[x for x in n.input],[x for x in n.output],a))
        g.k=0; g.uni={}; g.org={}; g.q8={}
    def new(g,h='t'): g.k+=1; return f'{h}_{g.k}'
    def index(g):
        g.prod={o:n for n in g.n for o in n.o if o}; g.use=collections.defaultdict(list)
        for n in g.n:
            for x in n.i:
                if x: g.use[x].append(n)
        for o in g.out: g.use[o].append(None)
    def replace(g,old,new):
        for n in g.n: n.i=[new if x==old else x for x in n.i]
        g.out=[new if x==old else x for x in g.out]
    def dce(g):
        while True:
            live=set(g.out)
            for n in g.n: live.update(n.i)
            k=[n for n in g.n if any(o in live for o in n.o)]
            if len(k)==len(g.n): break
            g.n=k
        live=set(x for n in g.n for x in n.i)|set(g.out); g.C={k:v for k,v in g.C.items() if k in live}; g.index()

def sort(g):
    done=set(g.inp)|set(g.C)|{''}; left=g.n; out=[]
    while left:
        rest=[]
        for n in left:
            if all(x in done for x in n.i): out.append(n); done.update(n.o)
            else: rest.append(n)
        assert len(rest)<len(left), rest[:3]
        left=rest
    g.n=out; g.index()

def fold(g):
    """constants worked out, integer parts taken away, masks that are always true dropped"""
    from onnx.reference import ReferenceEvaluator
    C=g.C; U=g.uni; rep={}
    def r(x):
        while x in rep: x=rep[x]
        return x
    out=[]; prod={}
    def scalar(x):
        if x in U: return U[x]
        if x in C and C[x].size==1: return C[x].reshape(-1)[0]
        return None
    for n in g.n:
        n.i=[r(x) for x in n.i]; op=n.op
        if op=='Identity': rep[n.o[0]]=n.i[0]; continue
        if op=='DequantizeLinear' and n.i[0] not in C:
            q=prod.get(n.i[0])
            if q is not None and q.op=='QuantizeLinear': rep[n.o[0]]=q.i[0]; continue
        if op=='ConstantOfShape':
            v=n.a.get('value',np.zeros(1,np.float32)); U[n.o[0]]=v.reshape(-1)[0]; n.a={'value':v}
        elif op in('Cast','Unsqueeze','Squeeze','Expand','Reshape','Transpose','Slice','Concat','Gather','GatherElements','Tile') and n.i[0] in U and (op!='Concat' or all(x in U and U[x]==U[n.i[0]] for x in n.i)):
            v=U[n.i[0]]
            if op=='Cast': v=helper.tensor_dtype_to_np_dtype(n.a['to']).type(v)
            U[n.o[0]]=v
        elif op=='Mul' and n.i[0] in g.inp and n.i[1] in C and C[n.i[1]].size==1 and float(C[n.i[1]].reshape(-1)[0])==0.0:
            C[n.o[0]]=np.zeros(1,np.float32); continue                  # "the speed times nothing": an exporter's trick
        elif op=='IsNaN': U[n.o[0]]=np.False_
        elif op in('And','Or','Not','Equal','LessOrEqual') and all(x in U or (x in C and C[x].size==1) for x in n.i):
            v=[scalar(x) for x in n.i]; U[n.o[0]]=np.bool_({'And':lambda a,b:a and b,'Or':lambda a,b:a or b,'Not':lambda a:not a,'Equal':lambda a,b:a==b,'LessOrEqual':lambda a,b:a<=b}[op](*v))
        elif op=='Where' and scalar(n.i[0]) is not None:
            pick=n.i[1] if scalar(n.i[0]) else n.i[2]
            if n.i[0] in U and scalar(pick) is not None and pick not in U: U[n.o[0]]=scalar(pick)
            elif n.i[0] in U and pick in C: pass
            else: rep[n.o[0]]=pick; continue
        elif op=='Where' and scalar(n.i[1]) is not None and scalar(n.i[1])==scalar(n.i[2]) and False: pass
        elif op=='Mul' and any(scalar(x) is not None and float(scalar(x))==1.0 and (x in U) for x in n.i):
            k=0 if scalar(n.i[0]) is not None and n.i[0] in U and float(scalar(n.i[0]))==1 else 1
            if n.i[1-k] not in C: rep[n.o[0]]=n.i[1-k]; continue
        elif op=='Add' and any((x in U) and float(scalar(x))==0.0 for x in n.i):
            k=0 if n.i[0] in U and float(U[n.i[0]])==0 else 1
            if n.i[1-k] not in C: rep[n.o[0]]=n.i[1-k]; continue
        elif op in('Mul','Add','Sub','Div') and all(x in C and C[x].size==1 for x in n.i): pass
        if all((x in C or x=='') for x in n.i) and op not in('RandomNormalLike','ConstantOfShape') or (op=='ConstantOfShape' and n.i[0] in C):
            if op=='ConstantOfShape': C[n.o[0]]=np.full([int(v) for v in C[n.i[0]]],n.a['value'].reshape(-1)[0]); continue
            nd=helper.make_node(op,n.i,n.o,**{k:(nh.from_array(v) if isinstance(v,np.ndarray) else v) for k,v in n.a.items()})
            gr=helper.make_graph([nd],'x',[helper.make_tensor_value_info(x,helper.np_dtype_to_tensor_dtype(C[x].dtype),C[x].shape) for x in dict.fromkeys(n.i) if x],[helper.make_empty_tensor_value_info(o) for o in n.o])
            res=ReferenceEvaluator(helper.make_model(gr,opset_imports=[helper.make_opsetid('',19 if op in('DequantizeLinear','QuantizeLinear') else 17)])).run(None,{x:C[x] for x in n.i if x})
            for o,v in zip(n.o,res): C[o]=np.asarray(v)
            if op=='DequantizeLinear' and C[n.o[0]].size>64: g.q8[n.o[0]]=(n.i[0],np.asarray(C[n.i[1]],np.float32).reshape(-1),np.asarray(C[n.i[2]]).reshape(-1) if len(n.i)>2 and n.i[2] else np.zeros(1),C[n.i[0]])
            continue
        out.append(n)
        for o in n.o: prod[o]=n
    g.n=out; g.out=[r(x) for x in g.out]; g.dce()

def unquantize(g):
    """dynamic 8-bit products -> the same products in floats"""
    g.index()
    for n in list(g.n):
        if n.op not in('MatMulInteger','ConvInteger'): continue
        q=g.prod[n.i[0]]; assert q.op=='DynamicQuantizeLinear'; x=q.i[0]; kc=g.prod.get(n.i[1])
        if kc is not None:                             # weights that were left in floats and are rounded each time: as they are
            assert kc.op=='DynamicQuantizeLinear' and kc.i[0] in g.C,(n,kc); w=g.C[kc.i[0]].astype(np.float32); z=0
        else: w=g.C[n.i[1]].astype(np.float32); z=0 if False else g.C[n.i[3]].astype(np.float32) if len(n.i)>3 and n.i[3] else 0
        if np.ndim(z)==1 and np.size(z)>1: z=z.reshape((-1,)+(1,)*(w.ndim-1)) if n.op=='ConvInteger' else z
        c=g.use[n.o[0]]; assert len(c)==1 and c[0].op=='Cast',c; u=g.use[c[0].o[0]]; assert len(u)==1 and u[0].op=='Mul',u
        s=[y for y in u[0].i if y!=c[0].o[0]][0]; m=g.prod[s]; assert m.op=='Mul'; sv=np.float32(1) if kc is not None else g.C[[y for y in m.i if y in g.C][0]].astype(np.float32)
        name=g.new('dq'); 
        if n.op=='ConvInteger' and sv.size>1: sv=sv.reshape((-1,1,1))
        g.C[name]=np.float32((w-z)*sv); g.quant=True
        if kc is None: g.q8[name]=(n.i[1],np.asarray(sv,np.float32).reshape(-1),np.asarray(z).reshape(-1),g.src[n.i[1]])
        g.n.append(N('MatMul' if n.op=='MatMulInteger' else 'Conv',[x,name],[u[0].o[0]],n.a if n.op=='ConvInteger' else {}))
        g.n.remove(u[0])
    g.index()
    for n in list(g.n):                            # a row of a table that is kept in 8 bits
        if n.op=='DequantizeLinear' and n.i[0] in g.prod and g.prod[n.i[0]].op=='Gather':
            q=g.prod[n.i[0]]; t=g.new('dq'); g.C[t]=np.float32((g.C[q.i[0]].astype(np.float32)-g.C[n.i[2]].astype(np.float32))*g.C[n.i[1]].astype(np.float32)); g.q8[t]=(q.i[0],g.C[n.i[1]].astype(np.float32).reshape(-1),g.C[n.i[2]].reshape(-1),g.C[q.i[0]]); q.i[0]=t; q.o=n.o; g.n.remove(n)
    g.dce(); sort(g)


def fval(g,x): return float(g.C[x].reshape(-1)[0]) if x in g.C and g.C[x].size==1 else None
def sole(g,x): return len(g.use[x])==1 and g.use[x][0] is not None

def conv_bias(g):
    g.index()
    for n in list(g.n):                            # a convolution's bias, added afterwards
        if n.op=='Conv' and len(n.i)==2 and sole(g,n.o[0]) and g.use[n.o[0]][0].op=='Add':
            u=g.use[n.o[0]][0]; b=[y for y in u.i if y!=n.o[0]][0]
            if b in g.C and g.C[b].size==g.C[n.i[1]].shape[0]: x=g.new('dq'); g.C[x]=g.C[b].reshape(-1); n.i.append(x); n.o=u.o; g.n.remove(u); g.index()
    sort(g); g.dce()

def fuse_lin(g):
    g.index()
    for n in list(g.n):
        if n.op!='MatMul' or n.i[1] not in g.C or g.C[n.i[1]].ndim!=2: continue
        n.op='lin'
        if sole(g,n.o[0]):
            u=g.use[n.o[0]][0]
            if u.op=='Add':
                b=[x for x in u.i if x!=n.o[0]][0]
                if b in g.C and g.C[b].size==g.C[n.i[1]].shape[1]: n.i.append(b); n.o=u.o; g.n.remove(u); g.index()
    sort(g)

def fuse_gelu(g):
    g.index()
    for e in [n for n in g.n if n.op=='Erf']:
        d=g.prod[e.i[0]]; assert d.op=='Div' and abs(fval(g,d.i[1])-math.sqrt(2))<1e-6; x=d.i[0]
        a=g.use[e.o[0]][0]; assert a.op=='Add' and 1.0 in [fval(g,y) for y in a.i]
        m=g.use[a.o[0]][0]; assert m.op=='Mul' and x in m.i
        h=g.use[m.o[0]][0]; assert h.op=='Mul' and 0.5 in [fval(g,y) for y in h.i]
        g.n.append(N('gelu',[x],h.o)); g.n.remove(h); g.index()
    g.dce(); sort(g)

def fuse_attend(g):
    g.index()
    for L in [n for n in g.n if n.op=='lin']:
        c=g.C[L.i[1]].shape[0]; seen=set(); st=[L.i[0]]; lins=[]; soft=0
        while st:
            x=st.pop()
            if x in seen or x not in g.prod: continue
            seen.add(x); p=g.prod[x]
            if p.op=='lin': lins.append(p); continue
            if p.op in('LayerNormalization','Conv','gelu','Range','Shape') : continue
            soft+=p.op=='Softmax'; st+=[y for y in p.i if y not in g.C]
        if soft!=1 or len(lins)!=1 or g.C[lins[0].i[1]].shape[1]!=3*c: continue
        # the number of heads: from the scale 1/sqrt(width) or the shapes given to Reshape
        hs={int(g.C[y].reshape(-1)[0]) for x in seen for y in g.prod[x].i if y in g.C and g.C[y].size==1 and g.C[y].dtype.kind=='i' and 1<g.C[y].reshape(-1)[0]<=32}|{int(v) for x in seen for y in g.prod[x].i if y in g.C and g.C[y].dtype.kind=='i' and 3<=g.C[y].size<=5 for v in g.C[y].reshape(-1) if 1<v<=32}
        L.i[0:1]=[g.new('att')]; g.n.append(N('attend',[lins[0].o[0]],[L.i[0]],{'c':c,'cand':sorted(hs),'halves':int(not any(g.prod[x].op=='Slice' and len(g.prod[x].i)>4 and g.C[g.prod[x].i[4]].tolist()==[2] for x in seen))}))
    g.dce(); sort(g)

T=[0,2,1]
def isT(g,x): return x in g.prod and g.prod[x].op=='Transpose' and list(g.prod[x].a['perm'])==T
def rows(g):
    """channels last everywhere: convolutions over time read rows, and the Transposes around them go away"""
    g.index(); new=[]
    for n in g.n:
        if n.op=='Conv' and g.C.get(n.i[1]) is not None and n.a.get('strides',[1])==[1]:
            w=g.C[n.i[1]]; k=w.shape[2]; gr=n.a.get('group',1)
            if w.shape[1]==1 and w.shape[0]==1 and gr==1: new.append(n); continue
            dl=n.a.get('dilations',[1])[0]; assert n.a.get('pads',[0,0])==[k//2*dl,k//2*dl] and (gr>1 or dl==1),n
            a,b=g.new(),g.new(); new.append(N('Transpose',[n.i[0]],[a],{'perm':T}))
            wn=g.new('w'); g.org[wn]=('dw' if gr>1 else 'conv',n.i[1])
            if gr>1: g.C[wn]=w[:,0,:].T.copy(); new.append(N('dw',[a,wn]+n.i[2:],[b],{'d':dl}))
            else: g.C[wn]=w.transpose(2,1,0).reshape(k*w.shape[1],w.shape[0]).copy(); new.append(N('conv',[a,wn]+n.i[2:],[b],{'k':k}))
            new.append(N('Transpose',[b],[n.o[0]],{'perm':T})); continue
        new.append(n)
    g.n=new; g.index()
    EL={'Split','Add','Mul','Sub','Div','Neg','Exp','Clip','Sigmoid','Tanh','gelu'}
    while True:
        ch=False
        for n in list(g.n):
            if n.op=='Transpose' and list(n.a['perm'])==T and isT(g,n.i[0]): g.n.remove(n); g.replace(n.o[0],g.prod[n.i[0]].i[0]); ch=True; break
            if n.op in EL|{'Concat','Slice'}:
                ds=[x for x in (n.i[:1] if n.op=='Split' else n.i) if x not in g.C and x!='']
                if not any(isT(g,x) for x in ds): continue
                if n.op in('Concat','Split') and n.a.get('axis',0) not in(1,-2): continue
                if n.op=='Slice' and not(len(n.i)>3 and n.i[3] in g.C and g.C[n.i[3]].tolist() in([1],[-2])): continue
                if n.op=='Slice' and any(x in g.prod and isT(g,x) for x in n.i[1:3]): continue
                data=[n.i[0]] if n.op in('Slice','Split') else ds
                if not all(isT(g,x) or len(g.use[x])>=1 and n.op in EL|{'Concat'} and x in g.trans for x in data): continue
                if any(x in g.C and g.C[x].size>1 for x in n.i) and n.op not in('Slice','Split'): continue
                o=g.new(); at=g.n.index(n); pre=[]; os=[o]+[g.new() for _ in n.o[1:]]
                def back(x):
                    if isT(g,x): return g.prod[x].i[0]
                    t=g.new(); pre.append(N('Transpose',[x],[t],{'perm':T})); return t
                i=[back(x) if x in data else x for x in n.i]; a=dict(n.a)
                if n.op in('Concat','Split'): a['axis']=2
                if n.op=='Slice': i[3]=g.new('c'); g.C[i[3]]=np.array([2])
                g.n[at:at+1]=pre+[N(n.op,i,os,a)]+[N('Transpose',[x],[y],{'perm':T}) for x,y in zip(os,n.o)]; g.index(); ch=True; break
        if not ch: break
        
    g.dce(); sort(g)
Graph.trans=set()

def dft(B,L,off):
    N_=2*(B-1); t=np.arange(L)+off; b=np.arange(B)[:,None]; w=2*np.pi*((b*t)%N_)/N_
    return np.cos(w),np.sin(w)
def fuse_stft(g):
    g.index(); 
    def window(K,B):
        L=K.shape[1]; w=K[0].astype(np.float64)
        for off in {0,(2*(B-1)-L)//2,-L//2}:
            c,s=dft(B,L,off)
            if K.shape[0]==2*B: ok=max(np.abs(K[:B]-w*c).max(),np.abs(K[B:]+w*s).max())<2e-5
            else: ok=np.abs(K-w*c).max()<2e-5
            if ok: return w,off
        return None
    done=set()
    for n in list(g.n):
        if n.op!='Conv' or id(n) in done or n.i[1] not in g.C or n.a.get('strides',[1])[0]<2: continue
        K=g.C[n.i[1]][:,0,:]; h=n.a['strides'][0]; L=K.shape[1]; assert n.a.get('pads',[0,0])==[0,0]
        mates=[m for m in g.use[n.i[0]] if m.op=='Conv' and m is not n and g.C[m.i[1]].shape==g.C[n.i[1]].shape and m.a['strides'][0]==h]
        re,im=g.new('re'),g.new('im')
        if mates:
            B=K.shape[0]; Q=g.C[mates[0].i[1]][:,0,:]; r=n if np.abs(K[0]).max()>1e-3 else mates[0]; j=mates[0] if r is n else n; K,Q=g.C[r.i[1]][:,0,:],g.C[j.i[1]][:,0,:]
            w=window(np.concatenate([K,Q]),B); assert w,n
            new=[N('Transpose',[re],r.o,{'perm':T}),N('Transpose',[im],j.o,{'perm':T})]; kill=[r,j]
        else:
            B=K.shape[0]//2; w=window(K,B); assert w,n
            c=g.new(); new=[N('Concat',[re,im],[c],{'axis':2}),N('Transpose',[c],n.o,{'perm':T})]; kill=[n]
        wn=g.new('win'); g.C[wn]=w[0].astype(np.float32)
        at=g.n.index(kill[0]); g.n[at:at]=[N('stft',[n.i[0],wn],[re,im],{'n':2*(B-1),'h':h,'off':w[1]%(2*(B-1))})]+new
        for k in kill: g.n.remove(k); done.add(id(k))
        g.index()
    for n in list(g.n):
        if n.op!='ConvTranspose' or g.C[n.i[1]].shape[0]<17: continue
        K=g.C[n.i[1]][:,0,:]; B=K.shape[0]//2; M=2*(B-1); L=K.shape[1]; w=K[0].astype(np.float64)*M; c,s=dft(B,L,0); t=np.full((B,1),2.0); t[0]=t[-1]=1
        s=s.copy(); s[0]=s[-1]=0
        err=max(np.abs(K[:B]*M-w*c*t).max(),np.abs(K[B:]*M+w*s*t).max()); assert err<1e-3,(n,err)
        wn=g.new('win'); g.C[wn]=w.astype(np.float32); x=g.new()
        at=g.n.index(n); g.n[at:at+1]=[N('Transpose',[n.i[0]],[x],{'perm':T}),N('istft',[x,wn],n.o,{'n':M,'h':n.a['strides'][0],'pad':n.a.get('pads',[0,0])[0]})]
        g.index()
    sort(g)

def fuse_small(g):
    g.index()
    # x[index] for whole rows, instead of an index for every number
    for n in list(g.n):
        if n.op=='GatherElements' and n.a.get('axis')==1:
            e=g.prod.get(n.i[1])
            if e and e.op=='Expand':
                u=g.prod.get(e.i[0])
                if u and u.op=='Unsqueeze': n.op='take'; n.i[1]=u.i[0]; n.a={}
    # e*cos(a), e*sin(a)
    for c in [n for n in g.n if n.op=='Cos']:
        s=[m for m in g.use[c.i[0]] if m.op=='Sin']
        if not s or not sole(g,c.o[0]) or not sole(g,s[0].o[0]): continue
        mc,ms=g.use[c.o[0]][0],g.use[s[0].o[0]][0]
        if mc.op!='Mul' or ms.op!='Mul': continue
        ec=[x for x in mc.i if x!=c.o[0]]; es=[x for x in ms.i if x!=s[0].o[0]]
        if ec!=es or not ec: continue
        g.n.append(N('polar',[ec[0],c.i[0]],[mc.o[0],ms.o[0]])); g.n.remove(mc); g.n.remove(ms); g.index()
    g.dce(); sort(g)

def fuse_pulses(g):
    """the band-limited pulse train: a train of pulses at the pitch of every frame"""
    g.index()
    for q in [n for n in g.n if n.op=='Sqrt']:
        m=g.prod.get(q.i[0])
        if not m or m.op!='Mul' or 2.0 not in [fval(g,x) for x in m.i]: continue
        r=[g.prod.get(x) for x in m.i if x in g.prod]
        if not r or r[0].op!='Reciprocal': continue
        cl=g.prod[r[0].i[0]]; ml=g.prod[cl.i[0]]; lim=[fval(g,x) for x in ml.i if x in g.C][0]; rc=g.prod[[x for x in ml.i if x in g.prod][0]]; freq=rc.i[0]
        ex=g.prod[freq]; ex=g.prod[ex.i[0]] if ex.op=='Reshape' else ex; assert ex.op=='Exp'
        ramp=[x for n in (g.prod[y] for y in g.prod[ex.i[0]].i) for x in n.i if x in g.C and g.C[x].size>8]; hop=g.C[ramp[0]].size
        dv=[u for u in g.use[ex.o[0]] if u.op=='Div'][0]; rate=fval(g,dv.i[1])
        st=[ex.i[0]]; f0=None; cen=[x for x in st]
        while st:
            p=g.prod.get(st.pop())
            if p is None: continue
            if p.op=='Log': f0=p.i[0]; break
            st+=[x for x in p.i if x not in g.C]
        out=g.use[q.o[0]][0]; assert out.op=='Mul' and f0
        # the phase, when something else needs it
        cu=[u for u in g.use[dv.o[0]] if u.op=='CumSum'][0]; th=None
        for x in g.prod:
            p=g.prod[x]
            if p.op=='Mul' and any(v and abs(v-2*math.pi)<1e-5 for v in [fval(g,y) for y in p.i]) and g.prod.get(p.i[0] if p.i[0] in g.prod else p.i[1]) and g.prod[p.i[0] if p.i[0] in g.prod else p.i[1]].op=='Sub': 
                z=[p]; 
                for u in g.use[x]:
                    if u.op=='Reshape': z.append(u)
                y=z[-1].o[0]; seen=set(); s2=[y]
                while s2:
                    w=s2.pop()
                    if w in seen or w not in g.prod: continue
                    seen.add(w); s2+=g.prod[w].i
                if dv.o[0] in seen: th=y
        assert th
        t=g.new('theta'); o=out.o[0]; new=N('pulses',[f0],[o,t],{'hop':hop,'rate':rate,'lim':lim})
        g.n.remove(out); g.n.append(new); g.index()
        for n in g.n:
            if n is not new and th in n.i: n.i=[t if x==th else x for x in n.i]
        g.dce()
    sort(g)

def fuse_blocks(g):
    g.index()
    def up(x,op): p=g.prod.get(x); return p if p is not None and p.op==op and (sole(g,x)) else None
    changed=True
    while changed:                                                           # a layer pair with GELU between
        changed=False
        for b in g.n:
            if b.op!='lin': continue
            q=up(b.i[0],'gelu'); a=q and up(q.i[0],'lin')
            if not a or len(a.i)<3 or len(b.i)<3: continue
            b.op='ffn'; b.i=[a.i[0],a.i[1],a.i[2],b.i[1],b.i[2]]; g.n.remove(q); g.n.remove(a); g.index(); changed=True; break
    for d in [n for n in g.n if n.op=='Add']:
        f=[g.prod.get(x) for x in d.i]; f=[p for p in f if p and p.op=='ffn' and sole(g,p.o[0])]
        gm=None
        if not f:
            for x in d.i:
                p=g.prod.get(x)
                if p and p.op=='Mul' and sole(g,x):
                    y=[z for z in p.i if z in g.C]; z=[z for z in p.i if z not in g.C]
                    if y and z and g.prod.get(z[0]) and g.prod[z[0]].op=='ffn' and sole(g,z[0]): gm=p; f=[g.prod[z[0]]]; gc=y[0]
        if not f: continue
        f=f[0]; last=(gm or f).o[0]; mid=[x for x in d.i if x!=last][0]
        w=up(f.i[0],'dw')
        if w and w.a['d']==1:
            n2=up(w.i[0],'LayerNormalization'); ad=g.prod.get(mid)
            if gm or not n2 or n2.i[0]!=mid or not ad or ad.op!='Add': continue
            o=[g.prod.get(x) for x in ad.i]; o=[p for p in o if p and p.op=='lin' and g.prod.get(p.i[0]) and g.prod[p.i[0]].op=='attend' and sole(g,p.o[0])]
            if not o: continue
            o=o[0]; at=g.prod[o.i[0]]; qk=g.prod[at.i[0]]; n1=g.prod[qk.i[0]]; x=[z for z in ad.i if z!=o.o[0]][0]
            assert n1.op=='LayerNormalization' and n1.i[0]==x and len(g.use[mid])==2
            g.n.append(N('block',[x]+n1.i[1:]+qk.i[1:]+o.i[1:]+n2.i[1:]+w.i[1:]+f.i[1:],d.o,{'eps':n1.a['epsilon'],'c':at.a['c'],'cand':at.a['cand'],'halves':at.a['halves']}))
        else:
            n=up(f.i[0],'LayerNormalization'); w=n and up(n.i[0],'dw')
            if not w or w.i[0]!=mid: continue
            g.n.append(N('cnx',[mid]+w.i[1:]+n.i[1:]+f.i[1:]+([gc] if gm else []),d.o,{'eps':n.a['epsilon'],'d':w.a['d']}))
        g.n.remove(d); g.index()
    g.dce(); sort(g)

def compile_(key):
    g=Graph(f'/dev/shm/tv/{key}.onnx')
    if any(n.op in('MatMulInteger','ConvInteger') for n in g.n): unquantize(g)
    fold(g); fold(g); conv_bias(g); fuse_lin(g); fuse_gelu(g); fuse_attend(g); fuse_stft(g); rows(g); fuse_small(g); fuse_pulses(g); fuse_blocks(g); g.dce(); return g
if __name__=='__main__':
    for k in [x for x in sys.argv[1:] if x[0]!='-']:
        g=compile_(k); print(k,len(g.n),dict(collections.Counter(n.op for n in g.n).most_common()),'consts %.1f MB'%(sum(v.nbytes for v in g.C.values())/1e6))
        if '-v' in sys.argv:
            for n in g.n: print('  ',n)
