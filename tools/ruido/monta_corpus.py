import numpy as np, soundfile as sf, librosa, glob, os, random
random.seed(3); np.random.seed(3)
SR=48000
def load(p):
    x,sr=librosa.load(p,sr=SR,mono=True); return x.astype(np.float32)
dfn='/root/.cargo/git/checkouts/deepfilternet-6ca5774fd310b300/7b14b89/assets/'
speech=[load(dfn+'clean_freesound_33711.wav')]+[load(p) for p in sorted(glob.glob('src/libri_*.ogg'))]
speech=[s[:SR*8]/max(1e-6,np.abs(s).max())*0.5 for s in speech]
noises={}
for p in sorted(glob.glob('src/esc_*.wav')):
    k=os.path.basename(p).split('_')[1] if not os.path.basename(p).startswith('esc_vacuum') else 'vacuum'
    k={'washing':'maquina','keyboard':'teclado'}.get(k,k)
    noises.setdefault(k,[]).append(load(p))
noises['ventilador']=[load(dfn+'noise_freesound_2530.wav')]
noises['rua']=[load(dfn+'noise_freesound_573577.wav')]
# conversa de fundo: 4 vozes sobrepostas, mais baixas e abafadas como num bar
def babble(n, skip):
    out=np.zeros(n,np.float32)
    others=[s for i,s in enumerate(speech) if i!=skip]
    for k,s in enumerate(others*2):
        s=np.roll(np.tile(s,3)[:n], random.randint(0,n))
        out+=s*random.uniform(0.5,1)
    return out
def fit(nz,n):
    z=np.concatenate(nz); z=np.tile(z,int(np.ceil(n/len(z)))+1)[:n]; return z
rms=lambda v: np.sqrt(np.mean(v**2)+1e-12)
meta=[]
names=sorted(noises)+['conversa']
for j,name in enumerate(names):
    for si,snr in enumerate([0,8]):
        sp=speech[(j+si)%len(speech)]
        n=len(sp)
        nz=babble(n,(j+si)%len(speech)) if name=='conversa' else fit(noises[name],n)
        # remove silêncio digital das amostras ESC (muitas têm trechos zerados)
        if rms(nz)<1e-5: continue
        act=np.abs(sp)>0.01
        g=rms(sp[act])/rms(nz)/10**(snr/20)
        mix=sp+g*nz
        pk=max(1,np.abs(mix).max()/0.95)
        tag=f'{name}_{snr:02d}'
        sf.write(f'corpus/{tag}_limpo.wav',sp/pk,SR,subtype='PCM_16')
        sf.write(f'corpus/{tag}_sujo.wav',mix/pk,SR,subtype='PCM_16')
        meta.append(tag)
open('corpus/lista.txt','w').write('\n'.join(meta))
print(len(meta), names)
