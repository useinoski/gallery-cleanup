import numpy as np, json, sys
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import StratifiedKFold
sel = json.load(open('/tmp/work/selection.json'))
F = np.load('/tmp/work/F_dev.npy'); n = len(sel); ns = 900
X = F[:n+ns]; U = F[n+ns:]
g = np.array([e['group'] for e in sel] + ['synthetic']*ns)
lab = [set(e['labels']) for e in sel] + [set()]*ns
people = np.array([bool(l & {'Person','Human face','Selfie','Smile','Woman','Man','Girl','Boy','Child','Face','Portrait'}) for l in lab])
y = (g=='alcohol').astype(int)
negw = float(sys.argv[2]) if len(sys.argv)>2 else 1.0
for C in [float(c) for c in sys.argv[1].split(',')]:
    oof = np.zeros(len(y))
    for tr, te in StratifiedKFold(5, shuffle=True, random_state=3).split(X, g):
        w = np.where(np.isin(g[tr], ['hard2','synthetic']), negw, 1.0)
        m = LogisticRegression(C=C, max_iter=8000, class_weight='balanced').fit(X[tr], y[tr], sample_weight=w)
        oof[te] = m.predict_proba(X[te])[:,1]
    m = LogisticRegression(C=C, max_iter=8000, class_weight='balanced').fit(X, y, sample_weight=np.where(np.isin(g, ['hard2','synthetic']), negw, 1.0))
    u = m.predict_proba(U)[:,1]
    print(f'C={C} negw={negw} user={np.round(u,3)}')
    for t in [0.8, 0.9, 0.95, 0.97, 0.98]:
        print(f'  t={t} recall={(oof[y==1]>=t).mean():.3f} random={(oof[g=="random"]>=t).mean():.4f} hard2={(oof[g=="hard2"]>=t).mean():.4f} people={(oof[(y==0)&people]>=t).mean():.4f} hard={(oof[g=="hard"]>=t).mean():.4f} synth={(oof[g=="synthetic"]>=t).mean():.4f}')
    np.save(f'/tmp/work/oof3_{C}_{negw}.npy', oof)
    json.dump({'w': m.coef_[0].tolist(), 'b': float(m.intercept_[0])}, open(f'/tmp/work/alc3_{C}_{negw}.json','w'))
