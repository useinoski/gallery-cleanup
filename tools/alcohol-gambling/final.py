import numpy as np, json
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import StratifiedKFold
sel = json.load(open('/tmp/work/selection.json')); g = np.array([e['group'] for e in sel])
people = np.array([bool(set(e['labels']) & {'Person','Human face','Selfie','Smile','Woman','Man','Girl','Boy','Child'}) for e in sel])
F = np.load('/tmp/work/F_eff8.npy'); X, U = F[:-2], F[-2:]
heads = {}; report = {}
for task, fa in [('alcohol', 0.005), ('gambling', 0.002)]:
    y = (g == task).astype(int); oof = np.zeros(len(y))
    for tr, te in StratifiedKFold(5, shuffle=True, random_state=3).split(X, g):
        oof[te] = LogisticRegression(C=0.03, max_iter=5000, class_weight='balanced').fit(X[tr], y[tr]).predict_proba(X[te])[:,1]
    thr = float(np.quantile(oof[g=='random'], 1-fa))
    r = {'threshold': round(thr,3), 'n_pos': int(y.sum()), 'recall': round(float((oof[y==1]>=thr).mean()),3),
         'fa_random': round(float((oof[g=='random']>=thr).mean()),4), 'fa_people': round(float((oof[(g=='random')&people]>=thr).mean()),4),
         'fa_hard': round(float((oof[g=='hard']>=thr).mean()),4), 'n_random': int((g=='random').sum()), 'n_hard': int((g=='hard').sum())}
    if task == 'alcohol':
        for sub in ['Cocktail','Beer','Wine','Whisky']:
            m = np.array([sub in e['labels'] for e in sel]) & (y==1); r['recall_'+sub] = round(float((oof[m]>=thr).mean()),3)
    m = LogisticRegression(C=0.03, max_iter=5000, class_weight='balanced').fit(X, y)
    r['user_photos'] = [round(float(v),3) for v in m.predict_proba(U)[:,1]]
    heads[task] = {'w': m.coef_[0].astype(np.float32).tolist(), 'b': float(m.intercept_[0]), 'threshold': round(thr,2)}
    report[task] = r; print(task, r)
json.dump(heads, open('/tmp/work/heads.json','w')); json.dump(report, open('/tmp/work/report.json','w'))
