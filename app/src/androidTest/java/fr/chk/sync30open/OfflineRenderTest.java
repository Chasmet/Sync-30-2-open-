package fr.chk.sync30open;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Debug;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class OfflineRenderTest {
 @Test public void rendersOffline() throws Exception {
  Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
  ConnectivityManager net=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
  assertNull("Network must already be disconnected",net.getActiveNetwork());
  File dir=new File(context.getExternalFilesDir(null),"validation");
  ModelStore store=new ModelStore(context);
  AtomicBoolean cancel=new AtomicBoolean();
  int seconds=Integer.parseInt(InstrumentationRegistry.getArguments().getString("seconds","5"));
  if(!store.installed())store.install(Uri.fromFile(new File(dir,"model.zip")),cancel);
  assertTrue(store.installed());
  File video=new File(dir,"video.mp4"),audio=new File(dir,"voice.wav");
  long start=SystemClock.elapsedRealtime();
  File result=new MediaPipeline(context).render(Uri.fromFile(video),Uri.fromFile(audio),
    new ClipSpec(seconds,0,0),store.active(),false,cancel,(pct,text)->{
     android.util.Log.i("Sync30Test",pct+"% "+text+" elapsedMs="+(SystemClock.elapsedRealtime()-start)+" pssKb="+Debug.getPss());
    });
  MediaExtractor ex=new MediaExtractor();
  try{
   ex.setDataSource(result.getAbsolutePath());
   int vi=MediaPipeline.track(ex,"video/"),ai=MediaPipeline.track(ex,"audio/");
   assertEquals("video/avc",ex.getTrackFormat(vi).getString(MediaFormat.KEY_MIME));
   assertEquals("audio/mp4a-latm",ex.getTrackFormat(ai).getString(MediaFormat.KEY_MIME));
   ex.selectTrack(vi);
   int frames=0;
   while(ex.getSampleTime()>=0){frames++;ex.advance();}
   assertEquals(seconds*25,frames);
  }finally{ex.release();}
  assertTrue(Math.abs(MediaPipeline.duration(context,Uri.fromFile(result))-seconds*1000L)<150);
  assertTrue(result.renameTo(new File(dir,"result.mp4")));
 }
}
