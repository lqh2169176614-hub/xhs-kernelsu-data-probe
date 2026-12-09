package local.xhs.dataprobe;

import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Authenticated end-to-end payload encryption for the local Wi-Fi console. */
public final class LanCrypto {
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private LanCrypto() {}

    public static byte[] keyFromHex(String value) throws Exception {
        if(value==null||!value.matches("[a-f0-9]{64}"))throw new Exception("invalid-pairing-key");
        byte[] result=new byte[32];
        for(int index=0;index<result.length;index++)result[index]=(byte)Integer.parseInt(value.substring(index*2,index*2+2),16);
        return result;
    }

    public static JSONObject seal(JSONObject value,byte[] key,SecureRandom random)throws Exception {
        byte[] nonce=new byte[NONCE_BYTES];random.nextBytes(nonce);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(TAG_BITS,nonce));
        byte[] encrypted=cipher.doFinal(value.toString().getBytes(StandardCharsets.UTF_8));
        return new JSONObject().put("nonce",Base64.getEncoder().withoutPadding().encodeToString(nonce))
            .put("ciphertext",Base64.getEncoder().withoutPadding().encodeToString(encrypted));
    }

    public static JSONObject open(JSONObject packet,byte[] key)throws Exception {
        if(packet==null||packet.length()!=2)throw new Exception("invalid-encrypted-packet");
        byte[] nonce=Base64.getDecoder().decode(packet.getString("nonce"));
        byte[] encrypted=Base64.getDecoder().decode(packet.getString("ciphertext"));
        if(nonce.length!=NONCE_BYTES||encrypted.length<16||encrypted.length>65536)throw new Exception("invalid-encrypted-packet-size");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(TAG_BITS,nonce));
        return new JSONObject(new String(cipher.doFinal(encrypted),StandardCharsets.UTF_8));
    }
}
