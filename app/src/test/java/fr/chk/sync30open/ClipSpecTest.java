package fr.chk.sync30open;
import org.junit.Test;
import static org.junit.Assert.*;
public class ClipSpecTest {
 @Test public void durations(){assertEquals(125,new ClipSpec(5,0,0).frames());assertEquals(250,new ClipSpec(10,0,0).frames());assertEquals(375,new ClipSpec(15,0,0).frames());}
 @Test(expected=IllegalArgumentException.class) public void rejectsShort(){new ClipSpec(15,1,0).validate(15000,20000);}
 @Test(expected=IllegalArgumentException.class) public void rejectsOther(){new ClipSpec(6,0,0);}
 @Test public void previewUsesThreeSeconds(){new ClipSpec(15,2,4).validate(5000,7000,true);}
 @Test(expected=IllegalArgumentException.class) public void previewRejectsShortAudio(){new ClipSpec(10,2,4).validate(5000,6999,true);}
 @Test public void exactSoraDuration(){assertEquals(245,new ClipSpec(0,0,0).resolveFrames(9800,15000,false));}
 @Test public void autoUsesBothOffsets(){assertEquals(175,new ClipSpec(0,1,3).resolveFrames(9800,10000,false));}
 @Test public void autoCapsAtFifteen(){assertEquals(375,new ClipSpec(0,0,0).resolveFrames(90000,90000,false));}
 @Test public void timestamp(){assertEquals(4960000,new ClipSpec(5,0,0).pts(124));}
}
