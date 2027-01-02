from pathlib import Path
import sys, numpy as np
from PIL import Image, ImageDraw, ImageChops
from generate_fx_layers import WHEELS
from scipy.ndimage import binary_fill_holes
p=Path(sys.argv[1]); out=Path(sys.argv[2]); out.mkdir(exist_ok=True)
def read(n):return Image.open(p/('fx_motion_'+n+'.png')).convert('RGBA')
def render(theta):
 body=read('body');occ=read('occlusion')
 for name,g in WHEELS.items():
  C=np.array(g['center'])
  A=np.array(g['basis'])
  t=np.deg2rad(theta)
  R=np.array([[np.cos(t),np.sin(t)],[-np.sin(t),np.cos(t)]])
  B=A@R@np.linalg.inv(A)
  matrix=np.column_stack([B,C-B@C]).flatten()
  for part in ['tire','hub']:
   tx=read(name+'_'+part+'_texture').transform(body.size,Image.Transform.AFFINE,matrix,Image.Resampling.BILINEAR)
   mask=read(name+'_'+part+'_mask').getchannel('A')
   tx.putalpha(ImageChops.multiply(mask,tx.getchannel('A')))
   body.alpha_composite(tx)
 body.alpha_composite(occ)
 return body
# Reconstruct the exact visible original from disjoint source layers. Only
# fully opaque fixed pixels are invariant under compositing. Transparent
# holes inside the original silhouette can expose moving spokes, never pixels
# outside the author's vehicle outline.
fixed=np.asarray(Image.alpha_composite(read('body'),read('occlusion')))
original=fixed.copy()
for wheel in ('front','rear'):
 for part in ('tire','hub'):original=np.bitwise_or(original,np.asarray(read(wheel+'_'+part)))
silhouette=binary_fill_holes(original[:,:,3]>0)
fixedMask=fixed[:,:,3]==255
sheet=Image.new('RGB',(1000,600),(32,35,38))
for i,angle in enumerate([0,20,45,90,130,180,235,315]):
 im=render(angle);actual=np.asarray(im)
 assert np.array_equal(actual[fixedMask],fixed[fixedMask]),f'{angle}: fixed pixel changed'
 assert not np.any((actual[:,:,3]>0)&~silhouette),f'{angle}: outside silhouette'
 print(f'PASS {angle} deg: opaque fixed pixels exact, no pixels outside silhouette')
 im.save(out/f'angle-{angle}.png')
 # show only wheels/underframe at 500 x 300 for detailed montage?
 im=im.crop((20,780,1260,1219)); im.thumbnail((500,200))
 x=(i%2)*500;y=(i//2)*150
 sheet.paste(im,(x,y),im); ImageDraw.Draw(sheet).text((x+8,y+5),str(angle),fill=(255,255,255))
sheet.save(out/'rotation-sheet.jpg',quality=95)
