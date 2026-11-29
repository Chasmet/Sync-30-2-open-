package fr.chk.sync30open;

import android.content.*;
import android.graphics.Bitmap;
import android.media.*;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class BackgroundRenderTest {
 @Test public void retainsCutawaysAndRendersAfterActivityCloses() throws Exception {
  android.app.Instrumentation inst=InstrumentationRegistry.getInstrumentation();
  Context context=inst.getTargetContext();
  ConnectivityManager net=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
  assertNull("Network must already be disconnected",net.getActiveNetwork());
  File dir=new File(context.getFilesDir(),"validation");
  ModelStore models=new ModelStore(context);
  if(!models.installed())models.install(Uri.fromFile(new File(dir,"model.zip")),new AtomicBoolean());
  RenderService.state(context).edit().clear().commit();
  Intent launch=new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  MainActivity activity=(MainActivity)inst.startActivitySync(launch);
  inst.waitForIdleSync();
  Uri v=Uri.fromFile(new File(dir,"video.mp4")),a=Uri.fromFile(new File(dir,"voice.wav"));
  final Exception[] startError={null};
  inst.runOnMainSync(()->{try{RenderService.enqueue(activity,v,a,new ClipSpec(5,0,0),false);}catch(Exception e){startError[0]=e;}});
  if(startError[0]!=null)throw startError[0];
  SharedPreferences job=RenderService.state(context);
  long start=SystemClock.elapsedRealtime();
  while(!"running".equals(job.getString("state",""))&&RenderService.pending(context)&&SystemClock.elapsedRealtime()-start<30000)Thread.sleep(200);
  assertEquals("running",job.getString("state",""));
  inst.runOnMainSync(activity::finish);
  inst.waitForIdleSync();
  while(RenderService.pending(context)&&SystemClock.elapsedRealtime()-start<100*60*1000L)Thread.sleep(1000);
  assertEquals(job.getString("message",""),"done",job.getString("state",""));
  String message=job.getString("message","");
  assertTrue(message,message.contains("images IA")&&message.contains("images originales"));
  File result=new File(context.getFilesDir(),"exports/"+job.getString("result",""));
  assertTrue(result.isFile());
  MediaExtractor ex=new MediaExtractor();
  try{
   ex.setDataSource(result.getAbsolutePath());
   int vi=MediaPipeline.track(ex,"video/"),ai=MediaPipeline.track(ex,"audio/");
   assertEquals("video/avc",ex.getTrackFormat(vi).getString(MediaFormat.KEY_MIME));
   assertEquals("audio/mp4a-latm",ex.getTrackFormat(ai).getString(MediaFormat.KEY_MIME));
   ex.selectTrack(vi);int frames=0;while(ex.getSampleTime()>=0){frames++;ex.advance();}
   assertEquals(125,frames);
  }finally{ex.release();}
  MediaMetadataRetriever retriever=new MediaMetadataRetriever();
  try{
   retriever.setDataSource(result.getAbsolutePath());
   Bitmap blank=retriever.getFrameAtTime(2500000L,MediaMetadataRetriever.OPTION_CLOSEST);
   assertNotNull(blank);
   long sum=0;int samples=0;
   for(int y=0;y<blank.getHeight();y+=8)for(int x=0;x<blank.getWidth();x+=8){int p=blank.getPixel(x,y);sum+=((p>>16)&255)+((p>>8)&255)+(p&255);samples+=3;}
   blank.recycle();assertTrue("Cutaway must remain black",sum/(double)samples<12);
  }finally{retriever.release();}
  assertTrue(Math.abs(MediaPipeline.duration(context,Uri.fromFile(result))-5000)<150);
  assertTrue(result.renameTo(new File(dir,"result.mp4")));
 }
}
