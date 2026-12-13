package myicsee.app.camera;
import org.junit.Test;
import static org.junit.Assert.*;
public class CameraGridPolicyTest {
    @Test public void pagesNeverSelectEmptyCell(){
        assertEquals(4,CameraGridPolicy.pageStart(7,6,4));
        assertEquals(6,CameraGridPolicy.cell(7,6,4,2));
        assertEquals(-1,CameraGridPolicy.cell(7,6,4,3));
        assertEquals(-1,CameraGridPolicy.pageTarget(7,6,4,1));
        assertEquals(0,CameraGridPolicy.pageTarget(7,6,4,-1));
        assertEquals(4,CameraGridPolicy.pageTarget(8,2,4,1));
        assertEquals(-1,CameraGridPolicy.pageStart(8,8,4));
        assertEquals(-1,CameraGridPolicy.pageStart(8,0,3));
    }
    @Test public void letterboxesBothOrientations(){
        assertArrayEquals(new int[]{640,360},CameraGridPolicy.fit(640,480,16.0/9));
        assertArrayEquals(new int[]{360,360},CameraGridPolicy.fit(640,360,1));
        assertArrayEquals(new int[]{0,0},CameraGridPolicy.fit(0,360,1));
        assertArrayEquals(new int[]{640,360},CameraGridPolicy.fit(640,360,Double.NaN));
    }
    @Test public void boundaryCasesPreserveJavaContract(){
        assertFalse(CameraGridPolicy.validMode(0));
        assertEquals(-1,CameraGridPolicy.pageStart(CameraProfile.LIMIT+1,0,1));
        assertEquals(-1,CameraGridPolicy.pageStart(0,0,1));
        assertEquals(-1,CameraGridPolicy.pageStart(1,-1,1));
        assertEquals(-1,CameraGridPolicy.pageTarget(8,0,4,0));
        assertEquals(-1,CameraGridPolicy.pageTarget(8,0,4,-1));
        assertEquals(-1,CameraGridPolicy.cell(8,0,4,-1));
        assertEquals(-1,CameraGridPolicy.cell(8,0,4,4));
        assertArrayEquals(new int[]{1,360},CameraGridPolicy.fit(640,360,Double.MIN_VALUE));
        assertArrayEquals(new int[]{640,1},CameraGridPolicy.fit(640,360,Double.MAX_VALUE));
        assertArrayEquals(new int[]{640,360},CameraGridPolicy.fit(640,360,Double.POSITIVE_INFINITY));
        assertArrayEquals(new int[]{0,0},CameraGridPolicy.fit(640,-1,1));
    }
}
