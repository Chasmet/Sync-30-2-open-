package fr.chk.sync30open;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class WhisperMelTest {
 @Test public void silentPaddingAndActiveBands()throws Exception{
  File f=File.createTempFile("sync30-filter",".bin");
  try{
   ByteBuffer bytes=ByteBuffer.allocate(201*80*4).order(ByteOrder.LITTLE_ENDIAN);
   bytes.putFloat((5*80+2)*4,1f);
   try(FileOutputStream out=new FileOutputStream(f)){out.write(bytes.array());}
   float[] silence=WhisperMel.compute(new float[48000],f);
   for(float value:silence)assertEquals(-1.5f,value,0f);
   float[] tone=new float[16000];
   for(int i=0;i<tone.length;i++)tone[i]=(float)Math.cos(2*Math.PI*i*5/400);
   float[] actual=WhisperMel.compute(tone,f);
   assertTrue(actual[2*3000+3]>actual[3]);
   assertEquals(actual[3],actual[2*3000+1500],0f);
   assertArrayEquals(actual,WhisperMel.compute(Arrays.copyOf(tone,480000),f),0f);
  }finally{f.delete();}
 }
}
