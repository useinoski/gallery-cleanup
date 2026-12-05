import torch, open_clip
CFG={
 '8m': dict(file='/tmp/clip/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M.pt', cfg={"embed_dim":512,"vision_cfg":{"image_size":224,"layers":10,"width":256,"patch_size":16,"head_width":64},"text_cfg":{"context_length":77,"vocab_size":49408,"width":256,"heads":4,"layers":3}}),
 '40m': dict(file='/tmp/clip/TinyCLIP-ViT-40M-32-Text-19M-LAION400M.pt', cfg={"embed_dim":512,"vision_cfg":{"image_size":224,"layers":12,"width":512,"patch_size":32,"head_width":64},"text_cfg":{"context_length":77,"vocab_size":49408,"width":512,"heads":8,"layers":6}}),
}
def load(name):
    c=CFG[name]; m=open_clip.model.CLIP(**c['cfg'])
    sd=torch.load(c['file'],map_location='cpu',weights_only=True)['state_dict']
    out={}
    for k,v in sd.items():
        for p in ['_image_encoder.module.','_text_encoder.module.','_logit_scale.module.','module.']:
            if k.startswith(p): k=k[len(p):]; break
        out[k]=v
    missing,unexpected=m.load_state_dict(out,strict=False)
    print(name,'missing',missing,'unexpected',unexpected)
    return m.eval()
