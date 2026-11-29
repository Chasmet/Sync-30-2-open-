package fr.chk.sync30open;

import ai.onnxruntime.*;
import android.graphics.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import org.jtransforms.fft.FloatFFT_1D;

/** Local inference only, using real exported Whisper / MuseTalk / VAE weights. */
final class MuseTalk implements AutoCloseable {
 private static final OrtEnvironment ENV=OrtEnvironment.getEnvironment();
 private OrtSession encoder,predictor,decoder;
 private float[] hidden;
 private static OrtSession open(File f,int threads)throws OrtException {
  try(OrtSession.SessionOptions opt=new OrtSession.SessionOptions()){
   opt.setIntraOpNumThreads(threads);opt.setInterOpNumThreads(1);
   opt.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT);
   return ENV.createSession(f.getAbsolutePath(),opt);
  }
 }
 private static void validateTensor(NodeInfo node,long[] shape,String name)throws IOException{
  if(node==null||!(node.getInfo() instanceof TensorInfo))throw new IOException("Tenseur ONNX absent: "+name);
  TensorInfo info=(TensorInfo)node.getInfo();
  if(info.type!=OnnxJavaType.FLOAT||!Arrays.equals(info.getShape(),shape))
   throw new IOException("Type ou dimensions ONNX incompatibles: "+name+" "+Arrays.toString(info.getShape()));
 }
 static void validateGraphs(File dir)throws Exception{
  String[][] inputs={{"mel"},{"image"},{"latent","prompt"},{"latent"}};
  long[][][] inputShapes={{{1,80,3000}},{{1,3,256,256}},{{1,8,32,32},{1,50,384}},{{1,4,32,32}}};
  String[] models={"audio.onnx","encode.onnx","predict.onnx","decode.onnx"};
  String[] outputs={"hidden","latent","prediction","rgb"};
  long[][] outputShapes={{1,1500,5,384},{1,8,32,32},{1,4,32,32},{1,3,256,256}};
  for(int i=0;i<models.length;i++)try(OrtSession session=open(new File(dir,models[i]),1)){
   if(!session.getInputNames().equals(new HashSet<>(Arrays.asList(inputs[i])))||!session.getOutputNames().equals(Collections.singleton(outputs[i])))
    throw new IOException("Contrat ONNX incorrect: "+models[i]);
   Map<String,NodeInfo> in=session.getInputInfo(),out=session.getOutputInfo();
   for(int j=0;j<inputs[i].length;j++)validateTensor(in.get(inputs[i][j]),inputShapes[i][j],models[i]+"/"+inputs[i][j]);
   validateTensor(out.get(outputs[i]),outputShapes[i],models[i]+"/"+outputs[i]);
  }
 }
 MuseTalk(File dir,float[] audio,int threads)throws Exception{
  try{
   float[] mel=mel(audio,new File(dir,"mel.bin"));
   try(OrtSession whisper=open(new File(dir,"audio.onnx"),threads)){
    hidden=run(whisper,new String[]{"mel"},new float[][]{mel},new long[][]{{1,80,3000}},1500*5*384);
   }
   encoder=open(new File(dir,"encode.onnx"),threads);predictor=open(new File(dir,"predict.onnx"),threads);decoder=open(new File(dir,"decode.onnx"),threads);
  }catch(Exception e){close();throw e;}
 }
 private static float[] run(OrtSession s,String[] names,float[][] data,long[][] shapes,int size)throws Exception{
  Map<String,OnnxTensor> inputs=new HashMap<>();
  try{
   for(int i=0;i<names.length;i++)inputs.put(names[i],OnnxTensor.createTensor(ENV,FloatBuffer.wrap(data[i]),shapes[i]));
   try(OrtSession.Result result=s.run(inputs)){
    OnnxTensor output=(OnnxTensor)result.get(0);
    FloatBuffer buffer=output.getFloatBuffer();
    if(buffer==null||buffer.remaining()!=size)throw new IOException("Dimensions de sortie IA incorrectes");
    float[] value=new float[size];buffer.get(value);
    for(float v:value)if(Float.isNaN(v)||Float.isInfinite(v))throw new IOException("Sortie IA non finie");
    return value;
   }
  }finally{for(OnnxTensor tensor:inputs.values())tensor.close();}
 }
 private static float[] mel(float[] pcm,File filtersFile)throws Exception{
  byte[] raw=new byte[201*80*4];
  try(DataInputStream in=new DataInputStream(new FileInputStream(filtersFile))){in.readFully(raw);}
  float[] filters=new float[201*80];ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(filters);
  float[] padded=new float[480000];System.arraycopy(pcm,0,padded,0,Math.min(pcm.length,padded.length));
  float[] logmel=new float[80*3000],work=new float[800],hann=new float[400],power=new float[201];
  FloatFFT_1D fft=new FloatFFT_1D(400);
  for(int i=0;i<400;i++)hann[i]=(float)(0.5-0.5*Math.cos(2*Math.PI*i/400));
  float max=-Float.MAX_VALUE;
  for(int t=0;t<3000;t++){
   Arrays.fill(work,0);
   for(int j=0;j<400;j++){
    int p=t*160+j-200;if(p<0)p=-p;if(p>=padded.length)p=2*padded.length-2-p;
    work[j]=padded[p]*hann[j];
   }
   fft.realForwardFull(work);
   for(int k=0;k<=200;k++)power[k]=work[2*k]*work[2*k]+work[2*k+1]*work[2*k+1];
   for(int m=0;m<80;m++){
    float sum=0;for(int k=0;k<=200;k++)sum+=power[k]*filters[k*80+m];
    float v=(float)Math.log10(Math.max(1e-10f,sum));logmel[m*3000+t]=v;if(v>max)max=v;
   }
  }
  for(int i=0;i<logmel.length;i++)logmel[i]=(Math.max(logmel[i],max-8)+4)/4;
  return logmel;
 }
 Bitmap synthesize(Bitmap crop,int frame,int totalFrames)throws Exception{
  int[] pixels=new int[256*256];crop.getPixels(pixels,0,256,0,0,256,256);
  float[] image=new float[3*256*256];
  for(int i=0;i<pixels.length;i++){int p=pixels[i];image[i]=((p>>16)&255)/127.5f-1;image[pixels.length+i]=((p>>8)&255)/127.5f-1;image[2*pixels.length+i]=(p&255)/127.5f-1;}
  float[] latent=run(encoder,new String[]{"image"},new float[][]{image},new long[][]{{1,3,256,256}},8*32*32);
  float[] prompt=new float[50*384];
  int start=frame*2-4;
  for(int j=0;j<10;j++){int t=start+j;if(t>=0&&t<totalFrames*2)System.arraycopy(hidden,t*5*384,prompt,j*5*384,5*384);}
  float[] pred=run(predictor,new String[]{"latent","prompt"},new float[][]{latent,prompt},new long[][]{{1,8,32,32},{1,50,384}},4*32*32);
  float[] rgb=run(decoder,new String[]{"latent"},new float[][]{pred},new long[][]{{1,4,32,32}},3*256*256);
  // Feathered lower-face compositing. The neural network, not this mask, creates the lip motion.
  for(int i=0;i<pixels.length;i++){
   int x=i%256,y=i/256;
   float edge=Math.min(Math.min(x,255-x),255-y);
   float alpha=Math.max(0,Math.min(1,Math.min(edge/24f,(y-104)/32f)));
   pixels[i]=((int)(alpha*255)<<24)|(clamp(rgb[i])<<16)|(clamp(rgb[i+pixels.length])<<8)|clamp(rgb[i+2*pixels.length]);
  }
  return Bitmap.createBitmap(pixels,256,256,Bitmap.Config.ARGB_8888);
 }
 private static int clamp(float f){return Math.max(0,Math.min(255,Math.round(f*255)));}
 @Override public void close(){
  for(OrtSession s:new OrtSession[]{decoder,predictor,encoder})if(s!=null)try{s.close();}catch(Exception ignored){}
  decoder=predictor=encoder=null;hidden=null;
 }
}
