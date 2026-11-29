package fr.chk.sync30open;

import org.junit.Test;
import static org.junit.Assert.*;

public class PCMResampleTest {
 @Test public void exportFiveSecondsAt44100DoesNotOverflow(){
  MediaPipeline.PCM pcm=new MediaPipeline.PCM(16000,5);
  for(int i=0;i<pcm.stereo.length;i+=2){pcm.stereo[i]=12000;pcm.stereo[i+1]=-8000;}
  short[] result=pcm.resample(44100);
  assertEquals(441000,result.length);
  for(int i=0;i<result.length;i+=2){assertEquals(12000,result[i]);assertEquals(-8000,result[i+1]);}
 }
 @Test public void voiceResampleFromHighRateSupportsAllDurations(){
  for(int seconds:new int[]{3,5,10,15}){
   MediaPipeline.PCM pcm=new MediaPipeline.PCM(48000,seconds);
   java.util.Arrays.fill(pcm.stereo,(short)1234);
   short[] result=pcm.resample(16000);
   assertEquals(32000*seconds,result.length);
   assertEquals(1234,result[result.length-1]);
   assertEquals(1234,result[result.length/2]);
  }
 }
 @Test public void interpolationAndChannelOrderAreCorrect(){
  MediaPipeline.PCM pcm=new MediaPipeline.PCM(8000,1);
  pcm.stereo[0]=0;pcm.stereo[1]=100;
  pcm.stereo[2]=1000;pcm.stereo[3]=-100;
  short[] result=pcm.resample(16000);
  assertEquals(500,result[2]);assertEquals(0,result[3]);
  assertEquals(1000,result[4]);assertEquals(-100,result[5]);
 }
 @Test public void fractionalDurationKeepsExactSampleCount(){MediaPipeline.PCM pcm=new MediaPipeline.PCM(16000,9800000L);assertEquals(313600,pcm.stereo.length);assertEquals(864360,pcm.resample(44100).length);}
 @Test public void maximumSupportedRateDoesNotOverflow(){
  MediaPipeline.PCM pcm=new MediaPipeline.PCM(192000,15);
  pcm.stereo[pcm.stereo.length-2]=1000;
  pcm.stereo[pcm.stereo.length-1]=-1000;
  short[] result=pcm.resample(192000);
  assertEquals(pcm.stereo.length,result.length);
  assertEquals(1000,result[result.length-2]);assertEquals(-1000,result[result.length-1]);
 }
}
