#!/usr/bin/env python3
"""Pixel-preserving FX source decomposition; derived hidden texture samples only.
Requires Pillow, numpy, scipy. Original source remains untouched.
All coordinates are source PNG pixels; all masks are manually traced boundaries.
"""
import argparse
import hashlib
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw
from scipy.spatial import cKDTree
from scipy.ndimage import binary_fill_holes, binary_erosion

FRONT=(50,760)
REAR=(885,770)
# Outer boundaries extend past the silhouette, then are intersected with alpha.
# Visible boundaries follow fixed fender, fork, caliper and drive-unit edges.
FRONT_OUT=[(80,78),(59,105),(37,152),(20,207),(18,269),(32,328),(57,371),(91,414),(143,444),(205,450),(267,432),(315,402),(354,354),(369,307),(372,255),(373,199),(363,140),(349,97),(328,77),(290,67),(249,73),(211,74),(155,75)]
FRONT_OCC=[
# fixed fender: lower lip and fork shroud contour
[(60,50),(166,13),(240,27),(291,58),(314,68),(310,88),(301,107),(291,128),(281,151),(272,179),(263,207),(257,220),(250,220),(246,209),(246,183),(247,158),(242,137),(232,116),(215,99),(193,88),(168,82),(142,81),(116,84),(82,84),(72,81)],
# main fork, axle, brake caliper assembly
[(314,68),(340,66),(347,78),(348,102),(338,129),(330,146),(321,154),(315,160),(311,180),(322,183),(333,196),(337,214),(339,237),(336,257),(326,269),(314,270),(304,278),(291,286),(275,278),(258,275),(244,267),(230,263),(218,253),(214,239),(216,224),(225,209),(240,206),(245,195),(252,213),(260,209),(271,184),(282,156),(292,128),(302,95)],
# brake cable loop from fork back to caliper
[(341,93),(351,96),(356,110),(355,130),(350,151),(340,170),(330,181),(324,185),(322,180),(332,174),(341,153),(347,131),(350,112),(347,103),(341,100)]
]
REAR_OUT=[(38,274),(41,290),(56,322),(83,353),(115,371),(152,379),(188,376),(225,360),(255,334),(281,296),(294,259),(300,212),(300,175),(293,138),(276,104),(245,80),(218,60),(176,65),(140,82),(112,116),(86,158),(65,205)]
REAR_OCC=[
# seat/side cover & rear body above the wheel
[(10,6),(264,0),(312,133),(299,160),(277,159),(262,149),(249,141),(234,124),(222,111),(205,94),(186,87),(161,101),(142,117),(114,144),(90,172),(64,211),(47,246),(27,259),(14,259)],
# transmission and swingarm assembly, rear shock bolt, rear brake
[(32,260),(52,236),(68,210),(84,182),(115,119),(132,116),(151,122),(168,134),(188,144),(209,147),(219,140),(229,130),(240,134),(246,147),(245,172),(238,185),(234,201),(228,212),(227,228),(216,236),(211,249),(202,256),(194,267),(181,271),(168,266),(160,263),(145,266),(130,264),(119,262),(106,260),(90,263),(78,257),(68,259),(53,265),(39,271)],
# visible hardware and spring (fixed)
[(164,76),(181,41),(210,20),(222,30),(221,65),(231,80),(240,99),(242,119),(235,130),(227,145),(210,145),(194,143),(171,136),(145,124),(142,114),(155,100)],
# passenger footpeg/linkage and edge of underbody
[(18,239),(41,235),(58,229),(73,220),(82,222),(95,234),(108,242),(119,247),(155,252),(178,250),(185,255),(177,263),(151,267),(115,263),(90,259),(80,272),(66,272),(52,267),(35,274),(18,273)]
]
WHEELS={
 "front":{"offset":FRONT,"out":FRONT_OUT,"occ":FRONT_OCC,"center":(277,993),"basis":((108,-33),(0,143))},
 "rear":{"offset":REAR,"out":REAR_OUT,"occ":REAR_OCC,"center":(1067,970),"basis":((85,-23),(0,118))},
}
def poly(shape,offset,pts):
    im=Image.new("1",(shape[1],shape[0])); ImageDraw.Draw(im).polygon([(x+offset[0],y+offset[1]) for x,y in pts],fill=1)
    return np.asarray(im,dtype=bool)

def texture(src, known, rad, ang, part, g):
    # Erode selected source sectors away from the traced occlusion edge,
    # then reject coloured edge leakage from the violet body or reflector.
    # Use rotationally equivalent angular sectors before nearest fallback,
    # avoiding the fan-shaped smearing of a single edge pixel.
    valid=binary_erosion(known,iterations=4)
    rgb=src[:,:,:3].astype(float)
    colorful=((rgb.max(2)-rgb.min(2))>18)&(rgb.max(2)>48)
    valid &= ~colorful
    if part=='tire':
        valid &= src[:,:,3]>=250
    elif g['offset']==REAR:
        # Rear hub center is hidden behind the fixed drive unit/swingarm.
        # Sample only lower visible black rim sectors; never clone metallic
        # linkage, bolt or spring highlights into the rotating wheel.
        valid &= (rad>=.53) & (ang>=.55) & (ang<=2.25) & (rgb.max(2)<105)
    y,x=np.nonzero(valid)
    vals=src[y,x]; rv=rad[y,x]; av=ang[y,x]
    pts=np.column_stack([rv*9, av])
    aug=np.concatenate([pts,pts+[0,2*np.pi],pts-[0,2*np.pi]])
    tree=cKDTree(aug)
    extent=float(rad[known].max())+.04
    target=rad<=extent
    ty,tx=np.nonzero(target)
    coords=np.column_stack([rad[ty,tx]*9,ang[ty,tx]])
    _,idx=tree.query(coords,k=1,workers=-1)
    dst=np.zeros_like(src);dst[ty,tx]=vals[idx%len(vals)]
    # Repeat a broad, unobstructed source sector continuously around the
    # normalized wheel plane. This preserves real radial structure (rotor,
    # sidewall and tread) without rotating clipped fender fragments or
    # exposing a hole where the swingarm was. Smoothly blend 8-degree
    # sector overlaps to avoid radial seams.
    # These sectors are hand-checked against the original polar projection.
    front=(g["offset"]==FRONT)
    sector=(100,120) if front and part=="hub" else (145,60) if front else (58,60) if part=="hub" else (65,55)
    base=np.deg2rad(sector[0]);period=np.deg2rad(sector[1])
    r=rad[ty,tx]; pa=base+np.mod(ang[ty,tx]-base,period)
    cx,cy=g["center"];A=np.array(g["basis"])
    def sector_sample(phase):
        # Closest in the polar plane, limited to the clean sector via the
        # hard source mask. No synthetic geometry or external artwork.
        sv=phase.copy()
        rv2=r.copy()
        rr=np.column_stack([rv2*9,sv])
        _,ii=tree.query(rr,k=1,workers=-1)
        return vals[ii%len(vals)].astype(float)
    sampled=sector_sample(pa)
    overlap=np.deg2rad(8)
    # Crossfade both ends to the corresponding neighboring phase.
    at_end=pa>base+period-overlap
    mix=np.clip((pa-(base+period-overlap))/overlap,0,1)
    if np.any(at_end):
        next_sample=sector_sample(pa-period+overlap)
        sampled[at_end]=sampled[at_end]*(1-mix[at_end,None])+next_sample[at_end]*mix[at_end,None]
    dst[ty,tx]=np.rint(sampled).astype(np.uint8)
    if part=='tire':
        dst[ty,tx,3]=255
    return dst

def layer(src,mask):
    return np.where(mask[...,None],src,0).astype(np.uint8)

def save(out,name,a):
    p=out/("fx_motion_"+name+".png")
    Image.fromarray(a,"RGBA").save(p,optimize=True)

def main():
    p=argparse.ArgumentParser();p.add_argument('source',type=Path);p.add_argument('output',type=Path);args=p.parse_args()
    src=np.asarray(Image.open(args.source).convert('RGBA')).copy()
    # Fully transparent pixels contain no visible source information; preserve alpha,
    # canonicalize RGB there for exact recomposition check.
    src[src[:,:,3]==0]=0
    h,w=src.shape[:2]; Y,X=np.mgrid[:h,:w]
    assert (w,h)==(1290,1219), "FX geometry is source-specific"
    assert hashlib.sha256(args.source.read_bytes()).hexdigest()==SOURCE_SHA256
    out=args.output;out.mkdir(parents=True,exist_ok=True)
    static=np.ones((h,w),dtype=bool);occlusions=np.zeros_like(static); visible=[]
    for name,g in WHEELS.items():
        outmask=poly((h,w),g['offset'],g['out'])
        # Fill interior alpha holes (transparent spoke gaps) for a silhouette-only clip.
        silhouette=binary_fill_holes(src[:,:,3]>0)
        occ=np.zeros_like(static)
        for shape in g['occ']: occ|=poly((h,w),g['offset'],shape)
        occ&=outmask
        vis=outmask & ~occ & silhouette
        # Elliptical wheel coordinates. Tire tread outside the rim belongs to tire layer.
        dx=X-g['center'][0];dy=Y-g['center'][1]
        inv=np.linalg.inv(np.asarray(g['basis'],dtype=float))
        u=inv[0,0]*dx+inv[0,1]*dy;v=inv[1,0]*dx+inv[1,1]*dy
        rad=np.hypot(u,v);ang=np.arctan2(v,u)
        static &= ~outmask;occlusions|=occ
        for part,partial in [('tire',rad>1.),('hub',rad<=1.)]:
            support=vis & partial;visible.append(support)
            save(out,name+'_'+part,layer(src,support))
            # Alpha boundary applied here only at silhouette edge; interior alpha gaps
            # rotate with their underlying rim texture.
            clip=np.zeros_like(src);clip[support,:3]=255
            clip[support,3]=255
            edge=support & (src[:,:,3]>0) & (~binary_fill_holes(src[:,:,3]==255))
            # Preserve anti-aliased perimeter where source has non-opaque coverage.
            clip[edge,3]=src[edge,3]
            save(out,name+'_'+part+'_mask',clip)
            tex=texture(src,support,rad,ang,part,g)
            save(out,name+'_'+part+'_texture',tex)
        # Outmask regions not classified as visible belong to the static occlusion,
        # including transparent pixels and body fragments not participating in animation.
        occlusions |= outmask & ~vis
    save(out,'body',layer(src,static));save(out,'occlusion',layer(src,occlusions))
    # Disjoint source ownership with exact RGBA equality at every pixel.
    ownership=static.astype(np.uint8)+occlusions.astype(np.uint8)+sum(x.astype(np.uint8) for x in visible)
    assert np.all(ownership==1), 'non-exclusive pixel partition'
    result=layer(src,static)|layer(src,occlusions)
    for m in visible:result|=layer(src,m)
    assert np.array_equal(result,src)
    Image.fromarray(result).save(out/'rest_composite.png')
    print('PASS: source SHA, exact disjoint partition, exact visible RGBA reconstruction',args.source)
SOURCE_SHA256='c29c8ed14436e18f3b2080d85b7bd3bd35d4916022c4055b597b745baaac4cbe'
if __name__=='__main__':main()
