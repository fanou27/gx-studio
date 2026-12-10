import sys
from PIL import Image
c=Image.open(sys.argv[1]).convert('RGB'); j=Image.open(sys.argv[2]).convert('RGB')
W,H=j.size; diff=0; diff2=0
cp=c.load(); jp=j.load()
for y in range(H):
    for x in range(W):
        a=jp[x,y]; b=cp[x,2*y]; b2=cp[x,2*y+1]
        if a!=b: diff+=1
        if a!=b2: diff2+=1
print('points differents (lignes paires / impaires) :', diff, diff2, 'sur', W*H)
