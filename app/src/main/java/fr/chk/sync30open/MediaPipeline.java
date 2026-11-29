package fr.chk.sync30open;

import android.content.Context;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceLandmark;
import com.google.mlkit.vision.face.FaceContour;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;
import java.io.*;
import java.nio.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class MediaPipeline {
 interface Progress { void report(int percent,String message); }
 static final int AAC_RATE=44100;
 private final Context context;
 MediaPipeline(Context c){context=c.getApplicationContext();}
 static long duration(Context c,Uri uri)throws Exception{
  MediaMetadataRetriever r=new MediaMetadataRetriever();
  try{r.setDataSource(c,uri);String value=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);if(value==null)throw new IOException("Durée inconnue");return Long.parseLong(value);}
  finally{r.release();}
 }
 static void guard(AtomicBoolean cancel)throws IOException{
  if(cancel.get()||Thread.currentThread().isInterrupted())throw new IOException("Traitement annulé");
 }
 private void thermal(AtomicBoolean cancel)throws IOException{
  guard(cancel);
  if(Build.VERSION.SDK_INT>=29){
   PowerManager pm=(PowerManager)context.getSystemService(Context.POWER_SERVICE);
   if(pm.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_SEVERE)throw new IOException("Téléphone trop chaud. Laisser refroidir avant de recommencer.");
  }
 }
 static int track(MediaExtractor x,String prefix)throws IOException{
  for(int i=0;i<x.getTrackCount();i++)if(x.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith(prefix))return i;
  throw new IOException("Piste "+prefix+" introuvable");
 }
 static int integer(MediaFormat f,String name,int fallback){return f.containsKey(name)?f.getInteger(name):fallback;}
 static final class PCM {
  final int rate;final long durationUs;final short[] stereo;int copied;
  PCM(int r,int s){this(r,s*1000000L);}
  PCM(int r,long us){if(r<8000||r>192000||us<=0||us>15000000L)throw new IllegalArgumentException("Fréquence ou durée audio non prise en charge");rate=r;durationUs=us;stereo=new short[frameCount(r,us)*2];}
  static int frameCount(int rate,long us){return (int)((rate*us+999999L)/1000000L);}
  void put(ByteBuffer bytes,long pts,long start,int channels,int encoding){
   if(channels<1||channels>8)throw new IllegalArgumentException("Canaux audio non pris en charge");
   if(encoding!=AudioFormat.ENCODING_PCM_16BIT&&encoding!=AudioFormat.ENCODING_PCM_FLOAT)throw new IllegalArgumentException("Format PCM non pris en charge");
   bytes.order(ByteOrder.LITTLE_ENDIAN);
   int step=encoding==AudioFormat.ENCODING_PCM_FLOAT?4:2;
   long at=Math.round((pts-start)*rate/1000000.0);
   while(bytes.remaining()>=channels*step){
    short left=sample(bytes,encoding),right=channels==1?left:sample(bytes,encoding);
    for(int c=2;c<channels;c++)sample(bytes,encoding);
    if(at>=0&&at<stereo.length/2L){int i=(int)at*2;stereo[i]=left;stereo[i+1]=right;copied++;}
    at++;
   }
  }
  static short sample(ByteBuffer b,int e){
   if(e!=AudioFormat.ENCODING_PCM_FLOAT)return b.getShort();
   return (short)Math.max(-32768,Math.min(32767,Math.round(b.getFloat()*32767f)));
  }
  short[] resample(int target){
   if(target<8000||target>192000)throw new IllegalArgumentException("Fréquence cible non prise en charge");
   short[] out=new short[frameCount(target,durationUs)*2];int frames=stereo.length/2;
   for(int i=0;i<out.length/2;i++){
    // Promote before multiplication: i*rate overflows int on ordinary audio clips.
    double p=Math.min(frames-1,(long)i*rate/(double)target);int a=(int)p,b=Math.min(frames-1,a+1);double k=p-a;
    for(int ch=0;ch<2;ch++)out[i*2+ch]=(short)Math.round(stereo[a*2+ch]*(1-k)+stereo[b*2+ch]*k);
   }return out;
  }
  float[] mono(){
   short[] source=resample(16000);float[] out=new float[source.length/2];
   for(int i=0;i<out.length;i++)out[i]=(source[2*i]+source[2*i+1])/65536f;
   return out;
  }
 }
 PCM audio(Uri uri,int audioStart,int seconds,AtomicBoolean cancel)throws Exception{return audioDuration(uri,audioStart,seconds*1000000L,cancel);}
 PCM audioDuration(Uri uri,int audioStart,long durationUs,AtomicBoolean cancel)throws Exception{
  MediaExtractor x=new MediaExtractor();MediaCodec codec=null;boolean started=false;
  try{
   x.setDataSource(context,uri,null);
   int index=track(x,"audio/");x.selectTrack(index);
   MediaFormat f=x.getTrackFormat(index);String mime=f.getString(MediaFormat.KEY_MIME);
   long start=audioStart*1000000L,end=start+durationUs;
   x.seekTo(Math.max(0,start-1000000L),MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
   if("audio/raw".equals(mime)){
    PCM out=new PCM(f.getInteger(MediaFormat.KEY_SAMPLE_RATE),durationUs);
    ByteBuffer buffer=ByteBuffer.allocate(2*1024*1024);
    while(x.getSampleTime()>=0&&x.getSampleTime()<end){
     guard(cancel);buffer.clear();int n=x.readSampleData(buffer,0);if(n<0)break;buffer.position(0);buffer.limit(n);
     out.put(buffer,x.getSampleTime(),start,f.getInteger(MediaFormat.KEY_CHANNEL_COUNT),integer(f,MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT));x.advance();
    }
    if(out.copied<out.stereo.length/2.0*0.97)throw new IOException("Audio incomplet");return out;
   }
   codec=MediaCodec.createDecoderByType(mime);codec.configure(f,null,null,0);codec.start();started=true;
   boolean inEnd=false,outEnd=false;MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
   PCM out=null;int channels=0,encoding=AudioFormat.ENCODING_PCM_16BIT;long last=System.nanoTime();
   while(!outEnd){
    guard(cancel);
    if(!inEnd){int i=codec.dequeueInputBuffer(10000);if(i>=0){
     ByteBuffer b=codec.getInputBuffer(i);b.clear();int n=x.readSampleData(b,0);long pts=x.getSampleTime();
     if(n<0||pts<0||pts>=end+500000){codec.queueInputBuffer(i,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inEnd=true;}
     else{codec.queueInputBuffer(i,0,n,pts,0);x.advance();}last=System.nanoTime();
    }}
    int j=codec.dequeueOutputBuffer(info,10000);
    if(j==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
     MediaFormat of=codec.getOutputFormat();int rate=of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
     if(out!=null&&out.rate!=rate)throw new IOException("Changement de fréquence audio");
     if(out==null)out=new PCM(rate,durationUs);
     channels=of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);encoding=integer(of,MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);last=System.nanoTime();
    }else if(j>=0){
     if(info.size>0&&out!=null){ByteBuffer b=codec.getOutputBuffer(j);b.position(info.offset);b.limit(info.offset+info.size);out.put(b.slice(),info.presentationTimeUs,start,channels,encoding);}
     outEnd=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;codec.releaseOutputBuffer(j,false);last=System.nanoTime();
    }
    if(System.nanoTime()-last>15000000000L)throw new IOException("Décodeur audio bloqué");
   }
   if(out==null||out.copied<out.stereo.length/2.0*0.97)throw new IOException("Audio décodé incomplet");return out;
  }finally{if(codec!=null){if(started)try{codec.stop();}catch(Exception ignored){}codec.release();}x.release();}
 }
 private static final class Encoder implements AutoCloseable {
  final MediaCodec codec;final MediaMuxer muxer;final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
  int track=-1;boolean muxStarted,ended;
  Encoder(String mime,MediaFormat f,File file)throws IOException{
   MediaCodec c=MediaCodec.createEncoderByType(mime);MediaMuxer m=null;
   try{c.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);m=new MediaMuxer(file.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);c.start();}
   catch(Exception e){c.release();if(m!=null)m.release();throw new IOException("Encodeur incompatible: "+mime,e);}
   codec=c;muxer=m;
  }
  void drain(long wait)throws Exception{
   int i=codec.dequeueOutputBuffer(info,wait);
   while(i!=MediaCodec.INFO_TRY_AGAIN_LATER){
    if(i==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
     if(muxStarted)throw new IOException("Format encodeur modifié");
     track=muxer.addTrack(codec.getOutputFormat());muxer.start();muxStarted=true;
    }else if(i>=0){
     if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
      if(!muxStarted)throw new IOException("Piste non démarrée");
      ByteBuffer b=codec.getOutputBuffer(i);b.position(info.offset);b.limit(info.offset+info.size);muxer.writeSampleData(track,b,info);
     }
     ended=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;codec.releaseOutputBuffer(i,false);
     if(ended)return;
    }
    i=codec.dequeueOutputBuffer(info,0);
   }
  }
  int input(AtomicBoolean cancel)throws Exception{
   long deadline=System.nanoTime()+15000000000L;
   while(System.nanoTime()<deadline){guard(cancel);int i=codec.dequeueInputBuffer(10000);if(i>=0)return i;drain(0);}
   throw new IOException("Encodeur bloqué");
  }
  void finish(long pts,AtomicBoolean cancel)throws Exception{
   codec.queueInputBuffer(input(cancel),0,0,pts,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
   long deadline=System.nanoTime()+20000000000L;
   while(!ended&&System.nanoTime()<deadline){guard(cancel);drain(10000);}
   if(!ended||!muxStarted)throw new IOException("Encodage incomplet");
  }
  @Override public void close(){try{codec.stop();}catch(Exception ignored){}codec.release();try{if(muxStarted)muxer.stop();}finally{muxer.release();}}
 }
 private static int byteRange(int v){return Math.max(0,Math.min(255,v));}
 private static void writeYuv(Image image,Bitmap frame,int[] p)throws IOException{
  int w=frame.getWidth(),h=frame.getHeight();frame.getPixels(p,0,w,0,0,w,h);
  Image.Plane[] planes=image.getPlanes();
  if(planes.length!=3)throw new IOException("Encodeur YUV incompatible");
  for(int plane=0;plane<3;plane++){
   ByteBuffer b=planes[plane].getBuffer();int base=b.position(),rs=planes[plane].getRowStride(),ps=planes[plane].getPixelStride(),factor=plane==0?1:2;
   for(int y=0;y<h/factor;y++)for(int x=0;x<w/factor;x++){
    int r=0,g=0,bl=0;for(int dy=0;dy<factor;dy++)for(int dx=0;dx<factor;dx++){
     int c=p[(y*factor+dy)*w+x*factor+dx];r+=(c>>16)&255;g+=(c>>8)&255;bl+=c&255;
    }
    r/=factor*factor;g/=factor*factor;bl/=factor*factor;
    int value=plane==0?((66*r+129*g+25*bl+128)>>8)+16:plane==1?((-38*r-74*g+112*bl+128)>>8)+128:((112*r-94*g-18*bl+128)>>8)+128;
    int pos=base+y*rs+x*ps;if(pos>=b.limit())throw new IOException("Plan YUV trop petit");b.put(pos,(byte)byteRange(value));
   }
  }
 }
 private static void audioEncode(PCM pcm,File path,AtomicBoolean cancel)throws Exception{
  short[] stereo=pcm.resample(AAC_RATE);
  MediaFormat fmt=MediaFormat.createAudioFormat("audio/mp4a-latm",AAC_RATE,2);
  fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);fmt.setInteger(MediaFormat.KEY_BIT_RATE,192000);
  try(Encoder e=new Encoder("audio/mp4a-latm",fmt,path)){
   int pos=0;while(pos<stereo.length){
    int i=e.input(cancel);ByteBuffer b=e.codec.getInputBuffer(i);b.clear();b.order(ByteOrder.LITTLE_ENDIAN);
    int n=Math.min(stereo.length-pos,(b.remaining()/4)*2);if(n==0)throw new IOException("Tampon AAC trop petit");
    for(int j=0;j<n;j++)b.putShort(stereo[pos+j]);
    e.codec.queueInputBuffer(i,0,n*2,pos/2*1000000L/AAC_RATE,0);pos+=n;e.drain(0);
   }
   e.finish(pcm.durationUs,cancel);
  }
 }
 private static void combine(File v,File a,File out,long end,AtomicBoolean cancel)throws Exception{
  MediaExtractor vx=new MediaExtractor(),ax=new MediaExtractor();MediaMuxer m=null;boolean started=false;
  try{
   vx.setDataSource(v.getAbsolutePath());ax.setDataSource(a.getAbsolutePath());
   int vi=track(vx,"video/"),ai=track(ax,"audio/");vx.selectTrack(vi);ax.selectTrack(ai);
   m=new MediaMuxer(out.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
   int vt=m.addTrack(vx.getTrackFormat(vi)),at=m.addTrack(ax.getTrackFormat(ai));m.start();started=true;
   ByteBuffer b=ByteBuffer.allocateDirect(16*1024*1024);MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
   int nv=0,na=0;
   while(true){
    guard(cancel);long vp=vx.getSampleTime(),ap=ax.getSampleTime();
    boolean hasV=vp>=0&&vp<end,hasA=ap>=0&&ap<end;
    if(!hasV&&!hasA)break;
    boolean video=hasV&&(!hasA||vp<=ap);MediaExtractor src=video?vx:ax;
    b.clear();int size=src.readSampleData(b,0);if(size<=0)throw new IOException("Piste incomplète");
    info.set(0,size,src.getSampleTime(),(src.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_SYNC)!=0?MediaCodec.BUFFER_FLAG_KEY_FRAME:0);
    b.position(0);b.limit(size);m.writeSampleData(video?vt:at,b,info);if(video)nv++;else na++;src.advance();
   }
   if(nv!=end*ClipSpec.FPS/1000000L||na==0)throw new IOException("Export sans vidéo ou audio");
  }finally{vx.release();ax.release();if(m!=null){try{if(started)m.stop();}finally{m.release();}}}
 }
 private static final class FaceRegion {
  final Rect box; final List<PointF> oval; final float seam;
  FaceRegion(Rect box,List<PointF> oval,float seam){this.box=box;this.oval=oval;this.seam=seam;}
  float[] mask(Rect actual){
   float[] coords=new float[oval.size()*2];
   for(int j=0;j<oval.size();j++){
    PointF p=oval.get(j);coords[j*2]=(p.x-actual.left)*256f/actual.width();coords[j*2+1]=(p.y-actual.top)*256f/actual.height();
   }
   return FaceBlend.mask(coords,(seam-actual.top)*256f/actual.height());
  }
 }
 private static FaceRegion faceRegion(Face face,int w,int h){
  FaceContour outline=face.getContour(FaceContour.FACE),bridge=face.getContour(FaceContour.NOSE_BRIDGE);
  FaceLandmark nose=face.getLandmark(FaceLandmark.NOSE_BASE);
  if(outline==null||bridge==null||nose==null||outline.getPoints().size()<20||bridge.getPoints().size()<2)return null;
  List<PointF> oval=outline.getPoints();List<PointF> b=bridge.getPoints();
  float left=w,right=0,bottom=0,top=h;
  for(PointF p:oval){left=Math.min(left,p.x);right=Math.max(right,p.x);top=Math.min(top,p.y);bottom=Math.max(bottom,p.y);}
  // The upstream crop centers the middle nose bridge landmark, not the detector-box midpoint.
  float mid=(b.get(0).y+b.get(b.size()-1).y)*.5f;
  float pad=(bottom-top)*.035f;
  float cropTop=2*mid-bottom;
  Rect box=new Rect(Math.max(0,(int)Math.floor(left)),Math.max(0,(int)Math.floor(cropTop)),Math.min(w,(int)Math.ceil(right)),Math.min(h,(int)Math.ceil(bottom+pad)));
  if(box.width()<64||box.height()<64||cropTop<top-(bottom-top)*.45f||mid>=bottom)return null;
  // Keep the nose and upper face intact, fade in before the actual lips.
  float seam=nose.getPosition().y-(bottom-top)*.025f;
  return new FaceRegion(box,oval,seam);
 }
 static Rect cropRect(Rect r,int w,int h){
  int margin=Math.round(r.width()*0.06f),bottom=Math.round(r.height()*0.08f);
  return new Rect(Math.max(0,r.left-margin),Math.max(0,r.top),Math.min(w,r.right+margin),Math.min(h,r.bottom+bottom));
 }
 File render(Uri video,Uri audio,ClipSpec spec,File models,boolean preview,AtomicBoolean cancel,Progress progress)throws Exception{
  int frames=spec.resolveFrames(duration(context,video),duration(context,audio),preview);
  long durationUs=spec.pts(frames);
  File temp=new File(context.getCacheDir(),"render-"+java.util.UUID.randomUUID());if(!temp.mkdirs())throw new IOException("Cache indisponible");
  File exportDir=new File(context.getFilesDir(),"exports");exportDir.mkdirs();
  File finalFile=new File(exportDir,(preview?"Apercu-":"Sync30-")+System.currentTimeMillis()+".mp4");
  File partial=new File(temp,"result.mp4"),videoOnly=new File(temp,"video.mp4"),audioOnly=new File(temp,"audio.mp4");
  MediaMetadataRetriever retriever=new MediaMetadataRetriever();
  FaceDetector detector=FaceDetection.getClient(new FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL).setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL).setMinFaceSize(0.08f).build());
  PowerManager.WakeLock lock=((PowerManager)context.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Sync30:render");
  try{
   lock.acquire(3*60*60*1000L);thermal(cancel);progress.report(2,"Décodage audio local");
   PCM pcm=audioDuration(audio,spec.audioStart,durationUs,cancel);float[] samples=pcm.mono();
   retriever.setDataSource(context,video);long start=spec.videoStart*1000000L;
   Bitmap first=retriever.getFrameAtTime(start,MediaMetadataRetriever.OPTION_CLOSEST);
   if(first==null)throw new IOException("Première image illisible");
   int heightLimit=context.getSharedPreferences(Updates.PREFS,0).getBoolean("export720",false)?720:1080;
   double scale=Math.min(1,Math.min((heightLimit*16.0/9)/Math.max(first.getWidth(),first.getHeight()),(double)heightLimit/Math.min(first.getWidth(),first.getHeight())));
   int w=Math.max(2,((int)(first.getWidth()*scale)/2)*2),h=Math.max(2,((int)(first.getHeight()*scale)/2)*2);first.recycle();
   MediaFormat f=MediaFormat.createVideoFormat("video/avc",w,h);
   f.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
   f.setInteger(MediaFormat.KEY_BIT_RATE,Math.min(8000000,Math.max(1000000,w*h*4)));
   f.setInteger(MediaFormat.KEY_FRAME_RATE,ClipSpec.FPS);f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
   progress.report(5,"Extraction neuronale de la voix");
   MuseTalk model=null;
   int processed=0,skipped=0;
   try(Encoder encoder=new Encoder("video/avc",f,videoOnly)){
    int[] yuvPixels=new int[w*h];
    Rect old=null;
    for(int i=0;i<frames;i++){
     thermal(cancel);Bitmap raw=retriever.getFrameAtTime(start+spec.pts(i),MediaMetadataRetriever.OPTION_CLOSEST);
     if(raw==null)throw new IOException("Image source absente: "+i);
     Bitmap scaled=Bitmap.createScaledBitmap(raw,w,h,true);Bitmap frame=scaled.copy(Bitmap.Config.ARGB_8888,true);
     if(scaled!=raw)scaled.recycle();raw.recycle();
     try{
      // Never abort a music-video montage just because a shot has no suitable face.
      List<Face> faces=Tasks.await(detector.process(InputImage.fromBitmap(frame,0)),10,TimeUnit.SECONDS);
      Rect box=null;FaceRegion region=null;
      if(faces.size()==1){
       Face face=faces.get(0);
       // A profile, occluded mouth or very small face is not a reliable lip-sync target.
       if(Math.abs(face.getHeadEulerAngleY())<=35f&&Math.abs(face.getHeadEulerAngleZ())<=40f
          &&face.getLandmark(FaceLandmark.MOUTH_LEFT)!=null&&face.getLandmark(FaceLandmark.MOUTH_RIGHT)!=null
          &&face.getLandmark(FaceLandmark.MOUTH_BOTTOM)!=null){
        region=faceRegion(face,w,h);
        if(region!=null)box=region.box;
       }
      }
      if(box!=null){
       if(old!=null&&Rect.intersects(old,box)){
        box=new Rect((old.left+2*box.left)/3,(old.top+2*box.top)/3,(old.right+2*box.right)/3,(old.bottom+2*box.bottom)/3);
       }
       old=new Rect(box);
       if(model==null)model=new MuseTalk(models,samples,context.getSharedPreferences(Updates.PREFS,0).getBoolean("eco",false)?1:3);
       Bitmap cut=Bitmap.createBitmap(frame,box.left,box.top,box.width(),box.height());
       Bitmap crop=Bitmap.createScaledBitmap(cut,256,256,true);
       Bitmap generated=null;
       try{
        // Absolute frame index preserves synchronization after cutaways.
        generated=model.synthesize(crop,i,frames,region.mask(box));
        new Canvas(frame).drawBitmap(generated,null,box,new Paint(Paint.FILTER_BITMAP_FLAG));
        processed++;
       }finally{if(generated!=null)generated.recycle();if(crop!=cut)crop.recycle();if(cut!=frame)cut.recycle();}
      }else{old=null;skipped++;}
      int input=encoder.input(cancel);
      Image img=encoder.codec.getInputImage(input);if(img==null)throw new IOException("Encodeur vidéo flexible non disponible");
      try{writeYuv(img,frame,yuvPixels);}finally{img.close();}
      encoder.codec.queueInputBuffer(input,0,w*h*3/2,spec.pts(i),0);encoder.drain(0);
      progress.report(8+(int)(82L*(i+1)/frames),"Images "+(i+1)+"/"+frames+" · IA "+processed+" · originales "+skipped);
     }finally{frame.recycle();}
    }
    encoder.finish(durationUs,cancel);
   }finally{if(model!=null)model.close();}
   if(processed==0)throw new IOException("Aucun visage exploitable dans le passage sélectionné. Aucun rendu IA publié.");
   progress.report(93,"Encodage de la bande sonore");
   audioEncode(pcm,audioOnly,cancel);
   progress.report(97,"Assemblage MP4");combine(videoOnly,audioOnly,partial,durationUs,cancel);
   // Publish only after both streams and complete render succeeded.
   if(!partial.renameTo(finalFile)){try(InputStream in=new FileInputStream(partial);OutputStream out=new FileOutputStream(finalFile)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){guard(cancel);out.write(b,0,n);}}}
   progress.report(100,"Terminé · "+processed+" images IA · "+skipped+" images originales");return finalFile;
  }catch(Exception e){finalFile.delete();throw e;}
  finally{if(lock.isHeld())lock.release();detector.close();retriever.release();ModelStore.remove(temp);}
 }
}
