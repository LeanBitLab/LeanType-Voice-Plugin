# Keeps only the 16 kHz weights of silero_vad.onnx, the only ones TinyASR reads: trim_silero_vad.py <in> <out>
import sys
def varint(b,p):
    r=s=0
    while True:
        c=b[p]; p+=1; r|=(c&127)<<s; s+=7
        if c<128: return r,p
def enc(n):
    o=b""
    while n>127: o+=bytes([n&127|128]); n>>=7
    return o+bytes([n])
def fields(b):
    p=0
    while p<len(b):
        s=p; k,p=varint(b,p); f,w=k>>3,k&7
        if w==0: v,p=varint(b,p)
        elif w==1: v=b[p:p+8]; p+=8
        elif w==5: v=b[p:p+4]; p+=4
        elif w==2: n,p=varint(b,p); v=b[p:p+n]; p+=n
        else: raise ValueError(w)
        yield f,w,v,b[s:p]
def name(t): return next((v.decode() for f,w,v,_ in fields(t) if f==8 and w==2),"")
out={}
def add(n,t): out[n]=t
def graph(g):
    for f,w,v,_ in fields(g):
        if f==5: add(name(v),v)            # initializer
        elif f==1:                          # node: 1 input 2 output 4 op 5 attribute
            outs=[x.decode() for a,b,x,_ in fields(v) if a==2]
            for a,b,x,_ in fields(v):
                if a==5:
                    for c,d,y,_ in fields(x):
                        if c==5 and d==2: # tensor attribute of a Constant node, named by the output
                            add(outs[0] if outs else "",y)
                        elif c==6: graph(y)
m=open(sys.argv[1],"rb").read(); head=b""
for f,w,v,raw in fields(m):
    if f==7: graph(v)
    elif f in (1,8): head+=raw
pfx="16k/" if "16k/stft.forward_basis_buffer" in out else "If_0_then_branch__Inline_0__"
keep={n:t for n,t in out.items() if n.startswith(pfx)}
def ld(f,b): return enc(f<<3|2)+enc(len(b))+b
def named(n,t): return b"".join(r for f,w,v,r in fields(t) if f!=8)+ld(8,n.encode())
g=b"".join(ld(5,named(n,t)) for n,t in keep.items())
open(sys.argv[2],"wb").write(head+ld(7,g))
print(pfx,len(keep),"of",len(out),"tensors,",len(m),"->",len(head+ld(7,g)))
