package fr.chk.sync30open;

import org.jtransforms.fft.FloatFFT_1D;
import java.io.*;
import java.nio.*;
import java.util.Arrays;

final class WhisperMel {
 private WhisperMel() {}
 static float[] compute(float[] pcm,File filtersFile) throws IOException {
  byte[] bytes=new byte[201*80*4];
  try(DataInputStream in=new DataInputStream(new FileInputStream(filtersFile))){in.readFully(bytes);}
  FloatBuffer weights=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
  float[][] bands=new float[80][201];
  int[] first=new int[80],last=new int[80];
  Arrays.fill(first,201);
  for(int k=0;k<=200;k++)for(int m=0;m<80;m++){
   float value=weights.get();
   bands[m][k]=value;
   if(value!=0){first[m]=Math.min(first[m],k);last[m]=k+1;}
  }
  float[] mel=new float[80*3000],work=new float[800],window=new float[400],power=new float[201];
  Arrays.fill(mel,-10f);
  int samples=Math.min(pcm.length,480000);
  int frames=Math.min(3000,(samples+200+159)/160);
  float max=-10f;
  FloatFFT_1D fft=new FloatFFT_1D(400);
  for(int j=0;j<400;j++)window[j]=(float)(0.5-0.5*Math.cos(2*Math.PI*j/400));
  for(int t=0;t<frames;t++){
   for(int j=0;j<400;j++){
    int p=Math.abs(t*160+j-200);
    if(p>=480000)p=959998-p;
    work[j]=p<samples?pcm[p]*window[j]:0;
   }
   fft.realForwardFull(work);
   for(int k=0;k<=200;k++)power[k]=work[2*k]*work[2*k]+work[2*k+1]*work[2*k+1];
   for(int m=0;m<80;m++){
    float sum=0;
    for(int k=first[m];k<last[m];k++)sum+=power[k]*bands[m][k];
    float log=(float)Math.log10(Math.max(1e-10f,sum));
    mel[m*3000+t]=log;
    max=Math.max(max,log);
   }
  }
  for(int i=0;i<mel.length;i++)mel[i]=(Math.max(mel[i],max-8f)+4f)/4f;
  return mel;
 }
}
