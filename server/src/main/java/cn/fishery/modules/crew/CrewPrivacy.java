package cn.fishery.modules.crew;

import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import static java.nio.charset.StandardCharsets.UTF_8;

@Component
final class CrewPrivacy {
    private final SecureRandom random=new SecureRandom();
    private final SecretKeySpec key;

    CrewPrivacy(Environment env) throws IOException {
        String configured=env.getProperty("FISH_CREW_KEY","");
        byte[] material=new byte[32];
        if(env.acceptsProfiles(Profiles.of("test")))random.nextBytes(material);
        else if(!configured.isBlank())material=Base64.getDecoder().decode(configured.strip());
        else if(env.acceptsProfiles(Profiles.of("dev"))){
            Path file=Path.of(System.getProperty("user.home"),".fishery","crew-dev.key");
            Files.createDirectories(file.getParent());
            if(!Files.exists(file)){
                random.nextBytes(material);
                try{Files.write(file,material,StandardOpenOption.CREATE_NEW);}
                catch(FileAlreadyExistsException concurrent){ /* Another dev process initialized the key. */ }
            }
            material=Files.readAllBytes(file);
        }else throw new IllegalStateException("请配置 FISH_CREW_KEY");
        if(material.length!=32)throw new IllegalStateException("船员数据密钥需要 32 字节");
        key=new SecretKeySpec(material,"AES");
    }

    String digest(String number){
        try{
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getEncoded(),"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(("crew-doc:"+number).getBytes(UTF_8)));
        }catch(GeneralSecurityException e){throw new IllegalStateException(e);}
    }

    String seal(String value){
        try{
            byte[] nonce=new byte[12];
            random.nextBytes(nonce);
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,key,new GCMParameterSpec(128,nonce));
            return Base64.getEncoder().encodeToString(nonce)+"."+Base64.getEncoder().encodeToString(cipher.doFinal(value.getBytes(UTF_8)));
        }catch(GeneralSecurityException e){throw new IllegalStateException(e);}
    }

    String open(String value){
        try{
            var parts=value.split("[.]",2);
            if(parts.length!=2)throw new IllegalStateException("船员数据格式不兼容");
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,Base64.getDecoder().decode(parts[0])));
            return new String(cipher.doFinal(Base64.getDecoder().decode(parts[1])),UTF_8);
        }catch(GeneralSecurityException e){throw new IllegalStateException("请检查船员数据密钥",e);}
    }
    String mask(String encrypted){
        var clear=open(encrypted);
        return "****"+clear.substring(Math.max(0,clear.length()-4));
    }
}
