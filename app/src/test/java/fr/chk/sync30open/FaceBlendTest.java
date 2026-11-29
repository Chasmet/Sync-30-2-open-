package fr.chk.sync30open;
import org.junit.Test;
import static org.junit.Assert.*;

public class FaceBlendTest {
 @Test public void preservesUpperFaceAndBackground(){
  float[] polygon={32,20,224,20,244,125,205,225,128,250,51,225,12,125};
  float[] m=FaceBlend.mask(polygon,128);
  assertEquals(0f,m[90*256+128],0f);
  assertEquals(0f,m[190*256+0],0f);
  assertEquals(0f,m[255*256+128],0f);
  assertEquals(1f,m[175*256+128],0f);
  assertTrue(m[134*256+128]>0f && m[134*256+128]<1f);
  for(float a:m)assertTrue(a>=0f&&a<=1f);
 }
 @Test(expected=IllegalArgumentException.class) public void rejectsAbsentContour(){FaceBlend.mask(new float[0],128);}
}
