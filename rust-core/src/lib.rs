use age::secrecy::ExposeSecret;
use jni::objects::{JClass, JString};
use jni::sys::{jint, jstring};
use jni::JNIEnv;
use std::fs::File;
use std::io::{BufReader, BufWriter, Read, Write};
use std::os::unix::io::FromRawFd;
use std::str::FromStr;

#[no_mangle]
pub extern "system" fn Java_com_jevano_pqcvault_VaultNative_generateKeypair<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let identity = age::pq::Identity::generate();
    let recipient = identity.to_public();
    let output = format!(
        "# public key: {}\n{}\n",
        recipient,
        identity.to_string().expose_secret()
    );
    env.new_string(output).unwrap().into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_jevano_pqcvault_VaultNative_extractPublicKey<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    key_content: JString<'local>,
) -> jstring {
    let content: String = env.get_string(&key_content).unwrap().into();
    for line in content.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with("AGE-SECRET-KEY-PQ-") {
            if let Ok(id) = age::pq::Identity::from_str(trimmed) {
                return env.new_string(id.to_public().to_string()).unwrap().into_raw();
            }
        } else if trimmed.starts_with("AGE-SECRET-KEY-") {
            if let Ok(id) = age::x25519::Identity::from_str(trimmed) {
                return env.new_string(id.to_public().to_string()).unwrap().into_raw();
            }
        }
    }
    env.new_string("ERROR: Invalid key").unwrap().into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_jevano_pqcvault_VaultNative_encryptFd<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    in_fd: jint,
    out_fd: jint,
    pub_key: JString<'local>,
) -> jstring {
    let pub_str: String = env.get_string(&pub_key).unwrap().into();
    let pub_trimmed = pub_str.trim();

    let recipient: Box<dyn age::Recipient + Send> = if pub_trimmed.starts_with("age1pq1") {
        match age::pq::Recipient::from_str(pub_trimmed) {
            Ok(r) => Box::new(r),
            Err(e) => return env.new_string(format!("ERROR: {:?}", e)).unwrap().into_raw(),
        }
    } else {
        match age::x25519::Recipient::from_str(pub_trimmed) {
            Ok(r) => Box::new(r),
            Err(e) => return env.new_string(format!("ERROR: {:?}", e)).unwrap().into_raw(),
        }
    };

    let in_file = unsafe { File::from_raw_fd(in_fd) };
    let out_file = unsafe { File::from_raw_fd(out_fd) };
    let mut reader = BufReader::with_capacity(256 * 1024, in_file);
    let writer = BufWriter::with_capacity(256 * 1024, out_file);

    let encryptor = match age::Encryptor::with_recipients(std::iter::once(recipient.as_ref())) {
        Ok(enc) => enc,
        Err(e) => return env.new_string(format!("ERROR: {:?}", e)).unwrap().into_raw(),
    };

    let mut age_writer = match encryptor.wrap_output(writer) {
        Ok(w) => w,
        Err(e) => return env.new_string(format!("ERROR: {:?}", e)).unwrap().into_raw(),
    };

    let mut buf = vec![0u8; 256 * 1024];
    loop {
        match reader.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => {
                if let Err(e) = age_writer.write_all(&buf[..n]) {
                    return env.new_string(format!("ERROR: {}", e)).unwrap().into_raw();
                }
            }
            Err(e) => return env.new_string(format!("ERROR: {}", e)).unwrap().into_raw(),
        }
    }

    if let Err(e) = age_writer.finish().and_then(|mut w| w.flush()) {
        return env.new_string(format!("ERROR: {}", e)).unwrap().into_raw();
    }

    env.new_string("OK").unwrap().into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_jevano_pqcvault_VaultNative_decryptFd<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    in_fd: jint,
    out_fd: jint,
    key_content: JString<'local>,
) -> jstring {
    let content: String = env.get_string(&key_content).unwrap().into();
    let mut identities: Vec<Box<dyn age::Identity>> = Vec::new();

    for line in content.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with("AGE-SECRET-KEY-PQ-") {
            if let Ok(id) = age::pq::Identity::from_str(trimmed) {
                identities.push(Box::new(id));
            }
        } else if trimmed.starts_with("AGE-SECRET-KEY-") {
            if let Ok(id) = age::x25519::Identity::from_str(trimmed) {
                identities.push(Box::new(id));
            }
        }
    }

    if identities.is_empty() {
        return env.new_string("ERROR: Tidak ada anak kunci valid").unwrap().into_raw();
    }

    let in_file = unsafe { File::from_raw_fd(in_fd) };
    let out_file = unsafe { File::from_raw_fd(out_fd) };
    let reader = BufReader::with_capacity(256 * 1024, in_file);
    let mut writer = BufWriter::with_capacity(256 * 1024, out_file);

    let decryptor = match age::Decryptor::new(reader) {
        Ok(d) => d,
        Err(e) => return env.new_string(format!("ERROR: {:?}", e)).unwrap().into_raw(),
    };

    let mut age_reader = match decryptor.decrypt(identities.iter().map(|i| i.as_ref())) {
        Ok(r) => r,
        Err(e) => return env.new_string(format!("ERROR: {:?}", e)).unwrap().into_raw(),
    };

    let mut buf = vec![0u8; 256 * 1024];
    loop {
        match age_reader.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => {
                if let Err(e) = writer.write_all(&buf[..n]) {
                    return env.new_string(format!("ERROR: {}", e)).unwrap().into_raw();
                }
            }
            Err(e) => return env.new_string(format!("ERROR: {}", e)).unwrap().into_raw(),
        }
    }

    if let Err(e) = writer.flush() {
        return env.new_string(format!("ERROR: {}", e)).unwrap().into_raw();
    }

    env.new_string("OK").unwrap().into_raw()
}
