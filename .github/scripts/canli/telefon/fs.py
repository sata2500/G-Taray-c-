import sys,statistics as st
rows=[];hd=None
for l in sys.stdin:
    l=l.strip()
    if l.startswith('Flags,'): hd=l.split(','); continue
    if hd and l[:1].isdigit() and l.count(',')>10:
        v=dict(zip(hd,map(int,[x for x in l.split(',') if x])))
        if v.get('Flags',1)&~4==0: rows.append(v)
def d(a,b): return [ (r[b]-r[a])/1e6 for r in rows if r.get(a,0)>0 and r.get(b,0)>0 and r[b]>=r[a] and r[b]-r[a]<5e8]
for n,a,b in (('bekleme','IntendedVsync','HandleInputStart'),('girdi+anim','HandleInputStart','PerformTraversalsStart'),('yerleşim','PerformTraversalsStart','DrawStart'),('çizim','DrawStart','SyncQueued'),('eşitleme','SyncStart','IssueDrawCommandsStart'),('komut','IssueDrawCommandsStart','SwapBuffers'),('swap→gpu','SwapBuffers','GpuCompleted'),('toplam','IntendedVsync','FrameCompleted')):
    x=sorted(d(a,b)); 
    if x: print(f'{n:12} orta {x[len(x)//2]:6.1f}  p90 {x[int(len(x)*.9)]:6.1f}  en çok {x[-1]:6.1f}  n={len(x)}')
