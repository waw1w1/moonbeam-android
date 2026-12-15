package com.limelight.binding.crypto;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

import org.bouncycastle.asn1.ASN1Encodable;
import org.bouncycastle.asn1.ASN1Encoding;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.ASN1Sequence;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DERNull;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.asn1.DERSet;
import org.bouncycastle.asn1.DERTaggedObject;
import org.bouncycastle.asn1.DERUTF8String;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo;
import org.bouncycastle.asn1.pkcs.RSAPrivateKey;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.Time;
import org.bouncycastle.asn1.x509.Validity;
import org.bouncycastle.util.io.pem.PemObject;
import org.bouncycastle.util.io.pem.PemReader;
import org.bouncycastle.util.io.pem.PemWriter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.Base64;

import com.limelight.LimeLog;
import com.limelight.nvstream.http.LimelightCryptoProvider;

public class AndroidCryptoProvider implements LimelightCryptoProvider {

    private final File certFile;
    private final File keyFile;

    private X509Certificate cert;
    private PrivateKey key;
    private byte[] pemCertBytes;

    private static final Object globalCryptoLock = new Object();

    public AndroidCryptoProvider(Context c) {
        File dir = c.getFilesDir();
        certFile = new File(dir, "client.crt");
        keyFile = new File(dir, "client.key");
    }

    private byte[] loadFileToBytes(File f) {
        if (!f.exists()) {
            return null;
        }

        try (final FileInputStream fin = new FileInputStream(f)) {
            byte[] fileData = new byte[(int) f.length()];
            return fin.read(fileData) == f.length() ? fileData : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static X509Certificate readCertificate(byte[] data) throws CertificateException {
        // Some Android parsers reject PEM with a preamble. Decode only for
        // the certificate factory. Pairing must still send the original bytes.
        if (data.length != 0 && data[0] != 0x30) {
            try (PemReader reader = new PemReader(new InputStreamReader(
                    new ByteArrayInputStream(data), StandardCharsets.US_ASCII))) {
                PemObject pem = reader.readPemObject();
                if (pem == null || !("CERTIFICATE".equals(pem.getType()) || "X509 CERTIFICATE".equals(pem.getType())))
                    throw new CertificateException("Missing PEM certificate");
                data = pem.getContent();
            } catch (IOException | RuntimeException e) {
                throw new CertificateException(e);
            }
        }
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        return (X509Certificate) factory.generateCertificate(new ByteArrayInputStream(data));
    }

    private static PrivateKey readKey(byte[] data) throws NoSuchAlgorithmException, InvalidKeySpecException {
        // Require one complete ASN.1 object even on platforms that ignore
        // trailing bytes. Wrap legacy PKCS#1 keys in memory for older Android.
        try {
            ASN1Sequence sequence = ASN1Sequence.getInstance(data);
            if (sequence.getObjectAt(1) instanceof ASN1Integer) {
                AlgorithmIdentifier rsa = new AlgorithmIdentifier(PKCSObjectIdentifiers.rsaEncryption, DERNull.INSTANCE);
                data = new PrivateKeyInfo(rsa, RSAPrivateKey.getInstance(sequence)).getEncoded();
            }
        } catch (IOException | RuntimeException e) {
            throw new InvalidKeySpecException(e);
        }
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(data));
    }

    private boolean loadCertKeyPair() {
        byte[] certBytes = loadFileToBytes(certFile);
        byte[] keyBytes = loadFileToBytes(keyFile);

        // If either file was missing, we definitely can't succeed
        if (certBytes == null || keyBytes == null) {
            LimeLog.info("Missing cert or key; need to generate a new one");
            return false;
        }

        try {
            cert = readCertificate(certBytes);
            pemCertBytes = certBytes;
            key = readKey(keyBytes);
        } catch (CertificateException e) {
            // May happen if the cert is corrupt
            LimeLog.warning("Corrupted certificate");
            return false;
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        } catch (InvalidKeySpecException e) {
            // May happen if the key is corrupt
            LimeLog.warning("Corrupted key");
            return false;
        }

        return true;
    }

    // This client has one fixed X.509 name and no extensions. Build that
    // structure directly so we need no general-purpose X.500 name parser.
    private static X509Certificate selfSigned(KeyPair pair, BigInteger serial, Date start, Date end)
            throws GeneralSecurityException, IOException {
        DERSequence commonName = new DERSequence(new ASN1ObjectIdentifier("2.5.4.3"),
                new DERUTF8String("NVIDIA GameStream Client"));
        DERSequence name = new DERSequence(new DERSet(commonName));
        AlgorithmIdentifier algorithm = new AlgorithmIdentifier(
                PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE);
        DERSequence body = new DERSequence(new ASN1Encodable[]{
                new DERTaggedObject(true, 0, new ASN1Integer(2)), // version 3
                new ASN1Integer(serial), algorithm, name,
                new Validity(new Time(start, Locale.ENGLISH), new Time(end, Locale.ENGLISH)),
                name, ASN1Sequence.getInstance(pair.getPublic().getEncoded())
        });
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(body.getEncoded(ASN1Encoding.DER));
        return readCertificate(new DERSequence(new ASN1Encodable[]{
                body, algorithm, new DERBitString(signer.sign())
        }).getEncoded());
    }

    @SuppressLint("TrulyRandom")
    private void generateCertKeyPair() {
        byte[] snBytes = new byte[8];
        new SecureRandom().nextBytes(snBytes);

        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            Date now = new Date();
            Calendar expiry = Calendar.getInstance();
            expiry.setTime(now);
            expiry.add(Calendar.YEAR, 20);
            cert = selfSigned(pair, new BigInteger(snBytes).abs(), now, expiry.getTime());
            key = pair.getPrivate();
        } catch (GeneralSecurityException | IOException e) {
            throw new RuntimeException(e);
        }
        LimeLog.info("Generated a new key pair");

        // Save the resulting pair
        saveCertKeyPair();
    }

    private void saveCertKeyPair() {
        try (final FileOutputStream certOut = new FileOutputStream(certFile);
             final FileOutputStream keyOut = new FileOutputStream(keyFile)
        ) {
            // The server expects a PEM certificate with LF line endings.
            StringWriter pem = new StringWriter();
            try (PemWriter writer = new PemWriter(pem)) {
                writer.writeObject(new PemObject("CERTIFICATE", cert.getEncoded()));
            }
            certOut.write(pem.toString().replace("\r", "").getBytes(StandardCharsets.US_ASCII));
            keyOut.write(key.getEncoded());

            LimeLog.info("Saved generated key pair to disk");
        } catch (IOException | CertificateEncodingException e) {
            // The client may have to pair again on the next launch.
            e.printStackTrace();
        }
    }

    // Called under globalCryptoLock. Publish the certificate, key and PEM as
    // one identity, including on first launch or after a corrupt file.
    private void ensureIdentity() {
        if (cert != null && key != null && pemCertBytes != null) return;
        if (!loadCertKeyPair()) {
            generateCertKeyPair();
            loadCertKeyPair();
        }
    }

    public X509Certificate getClientCertificate() {
        synchronized (globalCryptoLock) {
            ensureIdentity();
            return cert;
        }
    }

    public PrivateKey getClientPrivateKey() {
        synchronized (globalCryptoLock) {
            ensureIdentity();
            return key;
        }
    }

    public byte[] getPemEncodedClientCertificate() {
        synchronized (globalCryptoLock) {
            ensureIdentity();
            return pemCertBytes;
        }
    }

    @Override
    public String encodeBase64String(byte[] data) {
        return Base64.encodeToString(data, Base64.NO_WRAP);
    }
}
