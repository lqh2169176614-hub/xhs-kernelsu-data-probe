import local.xhs.dataprobe.LanCrypto;
import org.json.JSONObject;
import java.security.SecureRandom;

public final class LanCryptoTest {
    private static int checks;
    private static void check(boolean value,String label){checks++;if(!value)throw new AssertionError(label);}
    public static void main(String[] args)throws Exception {
        String secret="00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
        byte[] key=LanCrypto.keyFromHex(secret);JSONObject message=new JSONObject().put("action","status").put("actorId","private-id");
        JSONObject encrypted=LanCrypto.seal(message,key,new SecureRandom());
        check(!encrypted.toString().contains("private-id"),"packet contains no readable identity data");
        check(LanCrypto.open(encrypted,key).getString("actorId").equals("private-id"),"AES-GCM packet round-trips");
        check(!encrypted.getString("nonce").equals(LanCrypto.seal(message,key,new SecureRandom()).getString("nonce")),"encryption uses a fresh nonce");
        JSONObject tampered=new JSONObject(encrypted.toString());String body=tampered.getString("ciphertext");
        tampered.put("ciphertext",(body.charAt(0)=='A'?'B':'A')+body.substring(1));
        boolean rejected=false;try{LanCrypto.open(tampered,key);}catch(Exception expected){rejected=true;}
        check(rejected,"tampered payload is rejected");
        for(String invalid:new String[]{"", "xyz", secret.substring(2)}){
            boolean bad=false;try{LanCrypto.keyFromHex(invalid);}catch(Exception expected){bad=true;}
            check(bad,"invalid key shape is rejected");
        }
        JSONObject badPacket=new JSONObject(encrypted.toString()).put("nonce","AA");
        boolean badNonce=false;try{LanCrypto.open(badPacket,key);}catch(Exception expected){badNonce=true;}
        check(badNonce,"invalid nonce is rejected");
        System.out.println("PASS "+checks+" local Wi-Fi crypto checks");
    }
}
