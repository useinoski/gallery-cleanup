import sys, torch
sys.path.insert(0,'.'); from tinyclip_models import load
name=sys.argv[1]; m=load(name).visual.eval()
# Exact GELU becomes Erf, which LiteRT only runs with Flex ops; the tanh form is built in.
for mod in m.modules():
    for k,ch in mod.named_children():
        if isinstance(ch,torch.nn.GELU): setattr(mod,k,torch.nn.GELU(approximate='tanh'))
class W(torch.nn.Module):
    def __init__(s,v):
        super().__init__(); s.v=v
        s.register_buffer('mean',torch.tensor([0.48145466,0.4578275,0.40821073]).view(1,3,1,1)*255)
        s.register_buffer('std',torch.tensor([0.26862954,0.26130258,0.27577711]).view(1,3,1,1)*255)
    def forward(s,x):  # x: [1,224,224,3] RGB 0..255
        x=(x.permute(0,3,1,2)-s.mean)/s.std
        f=s.v(x); return f/f.norm(dim=-1,keepdim=True)
w=W(m).eval(); x=torch.rand(1,224,224,3)*255
torch.onnx.export(w,(x,),f'/tmp/clip/tinyclip_{name}.onnx',input_names=['image'],output_names=['embedding'],opset_version=17,dynamo=False)
print('ok')
