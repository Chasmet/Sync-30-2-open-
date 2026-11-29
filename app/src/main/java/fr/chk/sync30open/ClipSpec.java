package fr.chk.sync30open;

final class ClipSpec {
 static final int FPS=25;
 // Zero selects the common remaining duration, capped at 15 seconds.
 final int seconds, videoStart, audioStart;
 ClipSpec(int seconds,int videoStart,int audioStart) {
  if(seconds!=0 && seconds!=5 && seconds!=10 && seconds!=15) throw new IllegalArgumentException("Durée: automatique, 5, 10 ou 15 s");
  if(videoStart<0 || audioStart<0) throw new IllegalArgumentException("Début négatif");
  this.seconds=seconds; this.videoStart=videoStart; this.audioStart=audioStart;
 }
 void validate(long videoMs,long audioMs) {validate(videoMs,audioMs,false);}
 int length(boolean preview){return preview?3:seconds;}
 void validate(long videoMs,long audioMs,boolean preview){resolveFrames(videoMs,audioMs,preview);}
 int resolveFrames(long videoMs,long audioMs,boolean preview){
  long available=Math.min(videoMs-videoStart*1000L,audioMs-audioStart*1000L);
  if(available<40)throw new IllegalArgumentException("Médias trop courts à ces points de départ.");
  long requested=preview?3000L:seconds*1000L;
  if(!preview&&seconds==0)return (int)(Math.min(15000L,available)*FPS/1000L);
  if(available<requested)throw new IllegalArgumentException("Médias trop courts. Choisir la durée automatique ou réduire les points de départ.");
  return (int)(requested*FPS/1000L);
 }
 int frames(){return seconds*FPS;}
 long pts(int frame){return frame*1000000L/FPS;}
}
