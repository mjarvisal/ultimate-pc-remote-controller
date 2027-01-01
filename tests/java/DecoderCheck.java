package eu.pulzargames.remote;
import com.google.zxing.*;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.nio.*;
import java.util.*;

class DecoderCheck {
  public static void main(String[] args) throws Exception {
    byte[] data = new byte[92]; new Random(1600).nextBytes(data);
    String expected="urpc:1:"+Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    int count=0;
    for(String content: new String[]{ expected, "urpc:2:unrecognized", "https://example.com", expected+"x".repeat(90) }) {
      for(int degrees=0;degrees<360;degrees+=90)for(int stride : new int[]{1,2}) {
        int row=1280*stride+32;
        var plane=ByteBuffer.allocateDirect(row*720+7);
        byte[] white=new byte[plane.capacity()]; Arrays.fill(white,(byte)230); plane.put(white); plane.position(7);
        BitMatrix qr=new QRCodeWriter().encode(content,BarcodeFormat.QR_CODE,462,462);
        int edge=qr.getWidth();
        for(int x=0;x<edge;x++)for(int y=0;y<edge;y++) {
          int i=x,j=y;
          for(int k=0;k<degrees;k+=90) { int tmp=i; i=edge-j-1; j=tmp; }
          int px=640-edge/2+i,py=360-edge/2+j;
          plane.put(7+row*py+stride*px,(byte)(qr.get(x,y)?15:230));
        }
        var scanner=new QrImageDecoder(1280,720);
        scanner.load(plane,1280,720,row,stride);
        int[] pixels=new int[QrImageDecoder.PREVIEW*QrImageDecoder.PREVIEW]; scanner.preview(pixels);
        if (plane.position()!=7 || pixels[0]!=0xffe6e6e6)throw new AssertionError("preview or buffer");
        String actual=scanner.read(); scanner.clear();
        if(!Objects.equals(actual,content.equals(expected)?expected:null))throw new AssertionError(degrees+" "+stride+" "+actual);
        count++;
      }
    }
    System.out.println("PASS "+count+" QR decode, rotation, padded stride, and prefix/length filter cases");
  }
}
