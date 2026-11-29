package fr.chk.sync30open;

final class ClipSpec {
 static final int FPS=25;
 final int seconds, videoStart, audioStart;
 ClipSpec(int seconds,int videoStart,int audioStart) {
  if(seconds!=5 && seconds!=10 && seconds!=15) throw new IllegalArgumentException("Durée: 5, 10 ou 15 s");
  if(videoStart<0 || audioStart<0) throw new IllegalArgumentException("Début négatif");
  this.seconds=seconds; this.videoStart=videoStart; this.audioStart=audioStart;
 }
 void validate(long videoMs,long audioMs) {validate(videoMs,audioMs,false);}
 int length(boolean preview){return preview?3:seconds;}
 void validate(long videoMs,long audioMs,boolean preview) {
  int seconds=length(preview);
  if((videoStart+(long)seconds)*1000>videoMs || (audioStart+(long)seconds)*1000>audioMs)
   throw new IllegalArgumentException("Médias trop courts pour cette durée et ces points de départ.");
 }
 int frames(){return seconds*FPS;}
 long pts(int frame){return frame*1000000L/FPS;}
}
