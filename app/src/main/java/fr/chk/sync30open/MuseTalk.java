package fr.chk.sync30open;

import ai.onnxruntime.*;
import android.graphics.*;
import java.io.*;
import java.nio.*;
import java.util.*;

/** Local inference only, using real exported Whisper / MuseTalk / VAE weights. */
final class MuseTalk implements AutoCloseable {
 private static final OrtEnvironment ENV=OrtEnvironment.getEnvironment();
 private OrtSession encoder,predictor,decoder;
 private float[] hidden;
 private long encodeNs,predictNs,decodeNs;private int synthesized;
 private final int[] pixels=new int[256*256];
 private final float[] image=new float[3*256*256],prompt=new float[50*384];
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
   float[] mel=WhisperMel.compute(audio,new File(dir,"mel.bin"));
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
 Bitmap synthesize(Bitmap crop,int frame,int totalFrames,float[] alpha)throws Exception{
  if(alpha==null||alpha.length!=pixels.length)throw new IOException("Masque facial incompatible");
  crop.getPixels(pixels,0,256,0,0,256,256);
  for(int i=0;i<pixels.length;i++){int p=pixels[i];image[i]=((p>>16)&255)/127.5f-1;image[pixels.length+i]=((p>>8)&255)/127.5f-1;image[2*pixels.length+i]=(p&255)/127.5f-1;}
  long t=System.nanoTime();
  float[] latent=run(encoder,new String[]{"image"},new float[][]{image},new long[][]{{1,3,256,256}},8*32*32);
  encodeNs+=System.nanoTime()-t;
  Arrays.fill(prompt,0f);
  int start=frame*2-4;
  for(int j=0;j<10;j++){int audioIndex=start+j;if(audioIndex>=0&&audioIndex<totalFrames*2)System.arraycopy(hidden,audioIndex*5*384,prompt,j*5*384,5*384);}
  t=System.nanoTime();
  float[] pred=run(predictor,new String[]{"latent","prompt"},new float[][]{latent,prompt},new long[][]{{1,8,32,32},{1,50,384}},4*32*32);
  predictNs+=System.nanoTime()-t;
  t=System.nanoTime();
  float[] rgb=run(decoder,new String[]{"latent"},new float[][]{pred},new long[][]{{1,4,32,32}},3*256*256);
  decodeNs+=System.nanoTime()-t;synthesized++;
  // Blend only inside the detected face oval, with the original upper face intact.
  for(int i=0;i<pixels.length;i++){
   pixels[i]=(Math.round(alpha[i]*255)<<24)|(clamp(rgb[i])<<16)|(clamp(rgb[i+pixels.length])<<8)|clamp(rgb[i+2*pixels.length]);
  }
  return Bitmap.createBitmap(pixels,256,256,Bitmap.Config.ARGB_8888);
 }
 private static int clamp(float f){return Math.max(0,Math.min(255,Math.round(f*255)));}
 @Override public void close(){
  if(synthesized>0)android.util.Log.i("Sync30Profile","Neural frames="+synthesized+" encode_ms="+encodeNs/1000000L/synthesized+" unet_ms="+predictNs/1000000L/synthesized+" decode_ms="+decodeNs/1000000L/synthesized);
  synthesized=0;
  for(OrtSession s:new OrtSession[]{decoder,predictor,encoder})if(s!=null)try{s.close();}catch(Exception ignored){}
  decoder=predictor=encoder=null;hidden=null;
 }
}
