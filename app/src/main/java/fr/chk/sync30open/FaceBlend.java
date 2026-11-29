package fr.chk.sync30open;

/** A feathered face-oval mask in the exact coordinates of the neural crop.
 * Keeps original pixels outside the detected face and above the lower-face seam.
 * This is a geometric approximation, not the upstream learned face parser.
 */
final class FaceBlend {
 private FaceBlend(){}
 static float smooth(float v){v=Math.max(0f,Math.min(1f,v));return v*v*(3f-2f*v);}
 static float[] mask(float[] polygon,float seam){
  if(polygon==null||polygon.length<6||polygon.length%2!=0)throw new IllegalArgumentException("Contour du visage absent");
  for(float p:polygon)if(Float.isNaN(p)||Float.isInfinite(p))throw new IllegalArgumentException("Contour invalide");
  float[] mask=new float[256*256];
  for(int y=Math.max(0,(int)Math.floor(seam));y<256;y++){
   float vertical=smooth((y+.5f-seam)/16f);
   if(vertical==0)continue;
   for(int x=0;x<256;x++){
    float px=x+.5f,py=y+.5f,min=64f;
    boolean inside=false;
    for(int j=0,k=polygon.length-2;j<polygon.length;k=j,j+=2){
     float ax=polygon[k],ay=polygon[k+1],bx=polygon[j],by=polygon[j+1];
     if((ay>py)!=(by>py)&&px<(bx-ax)*(py-ay)/(by-ay)+ax)inside=!inside;
     float dx=bx-ax,dy=by-ay,d=dx*dx+dy*dy;
     float t=d==0?0:Math.max(0f,Math.min(1f,((px-ax)*dx+(py-ay)*dy)/d));
     float ex=px-ax-t*dx,ey=py-ay-t*dy;
     min=Math.min(min,ex*ex+ey*ey);
    }
    if(inside)mask[y*256+x]=vertical*smooth((float)Math.sqrt(min)/8f);
   }
  }
  return mask;
 }
}
