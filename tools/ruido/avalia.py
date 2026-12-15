import numpy as np, soundfile as sf, subprocess, sys, os, json, librosa
from concurrent.futures import ThreadPoolExecutor
from pesq import pesq
from pystoi import stoi
BIN='/home/claude/limpasom/native/target/release/examples/avalia'
tags=open('corpus/lista.txt').read().split()
configs=json.loads(sys.argv[1])
os.makedirs('out',exist_ok=True)
def sisdr(c,e):
    a=np.dot(c,e)/np.dot(c,c); t=a*c; return 10*np.log10(np.sum(t**2)/np.sum((e-t)**2)+1e-12)
def run(name,args,tag):
    o=f'out/{name}_{tag}.wav'
    if not os.path.exists(o):
        subprocess.run([BIN,f'corpus/{tag}_sujo.wav',o]+[str(v) for v in args],check=True)
    return o
def metr(tag,o):
    c,_=sf.read(f'corpus/{tag}_limpo.wav'); e,_=sf.read(o); n=min(len(c),len(e)); c=c[:n]; e=e[:n]
    c16=librosa.resample(c,orig_sr=48000,target_sr=16000); e16=librosa.resample(e,orig_sr=48000,target_sr=16000)
    try: pq=pesq(16000,c16,e16,'wb')
    except Exception: pq=float('nan')
    st=stoi(c,e,48000,extended=False)
    # pausas: onde a voz limpa está em silêncio (janelas de 20 ms)
    w=960; fr=lambda v: np.array([np.sqrt(np.mean(v[i:i+w]**2)+1e-12) for i in range(0,n-w,w)])
    fc,fe=fr(c),fr(e)
    sil=fc<fc.max()*0.01; act=fc>fc.max()*0.1
    res=20*np.log10(np.mean(fe[sil])+1e-9) if sil.any() else float('nan')
    # perda de voz: nível nos trechos de fala (saída − limpo), dB
    loss=20*np.log10(np.mean(fe[act])/np.mean(fc[act]))
    return dict(pesq=pq,stoi=st,sisdr=sisdr(c,e),resid=res,voz=loss)
res={}
for name,args in configs.items():
    with ThreadPoolExecutor(2) as ex: outs=list(ex.map(lambda t: run(name,args,t),tags))
    with ThreadPoolExecutor(2) as ex: ms=list(ex.map(lambda p: metr(*p),zip(tags,outs)))
    res[name]={t:m for t,m in zip(tags,ms)}
    agg={k:np.nanmean([m[k] for m in ms]) for k in ms[0]}
    print(f"{name:14s} PESQ {agg['pesq']:.2f}  STOI {agg['stoi']:.3f}  SI-SDR {agg['sisdr']:5.1f}  resíduo {agg['resid']:6.1f} dB  voz {agg['voz']:+.1f} dB",flush=True)
json.dump(res,open('res_%s.json'%('_'.join(configs)[:40]),'w'))
