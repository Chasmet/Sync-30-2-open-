package fr.chk.sync30open;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

final class WaveformView extends View {
 private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
 private final float[] peaks;
 WaveformView(Context context,float[] peaks){
  super(context);
  this.peaks=peaks;
  pen.setColor(0xff31d7f3);
  setContentDescription("Forme d’onde du passage audio sélectionné");
 }
 static float[] peaks(short[] stereo,int count){
  float[] peaks=new float[count];
  for(int i=0;i<stereo.length;i++){
   int bucket=(int)((long)i*count/stereo.length);
   peaks[bucket]=Math.max(peaks[bucket],Math.abs((int)stereo[i])/32768f);
  }
  return peaks;
 }
 @Override protected void onDraw(Canvas canvas){
  super.onDraw(canvas);
  float half=getHeight()/2f,step=getWidth()/(float)peaks.length;
  pen.setStrokeWidth(Math.max(1,step*.7f));
  for(int i=0;i<peaks.length;i++){
   float height=Math.max(1,peaks[i]*(half-2)),x=(i+.5f)*step;
   canvas.drawLine(x,half-height,x,half+height,pen);
  }
 }
}
