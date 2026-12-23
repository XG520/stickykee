package secure

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
)

// 本文件负责「服务端静态数据加密」：把 Cookie / Token 等认证凭据加密后再落库，
// 数据库里不出现任何明文凭据。
//
// 密钥来源（按优先级）：
//  1. 环境变量 SN_DATA_KEY：32 字节 hex / base64，或任意口令（内部 SHA-256 派生）；
//  2. 密钥文件 SN_DATA_KEY_FILE（默认 data/.data_key）：不存在时首次启动自动生成，权限 0600。
//
// 与 secure.Seal/Open（IM 通道会话密钥）复用同一套 AES-256-GCM 实现，密文格式为
// nonce||ciphertext||tag，字符串形式额外加 "v1:" 前缀便于版本演进与识别。
const (
	// DataKeyEnv 直接提供密钥的环境变量名。
	DataKeyEnv = "SN_DATA_KEY"
	// DataKeyFileEnv 指定密钥文件路径的环境变量名。
	DataKeyFileEnv = "SN_DATA_KEY_FILE"
	// DefaultDataKeyFile 默认密钥文件（与 data/stickykee.db 同一目录约定）。
	DefaultDataKeyFile = "data/.data_key"
	// sealedTextPrefix 密文字符串前缀。
	sealedTextPrefix = "v1:"
	// keySize AES-256 密钥长度。
	keySize = 32
)

// ErrKeyringUnavailable 未初始化密钥环。
var ErrKeyringUnavailable = errors.New("secure: keyring not initialized")

// Keyring 静态数据加解密器。零值为空实现，调用方需先用 LoadOrCreateKeyring 初始化。
type Keyring struct {
	key    []byte
	source string
}

// Source 返回密钥来源描述（用于启动日志，不含密钥本身）。
func (k *Keyring) Source() string {
	if k == nil {
		return "disabled"
	}
	return k.source
}

// Ready 是否可用。
func (k *Keyring) Ready() bool { return k != nil && len(k.key) == keySize }

// LoadOrCreateKeyring 按环境变量优先级装载密钥环。
//
// 生成的密钥文件只包含 32 字节随机数的 base64，权限 0600，不随代码分发；
// 生产环境建议用 SN_DATA_KEY 注入，便于集中管理与轮换。
func LoadOrCreateKeyring() (*Keyring, error) {
	if material := strings.TrimSpace(os.Getenv(DataKeyEnv)); material != "" {
		key, err := deriveKey([]byte(material))
		if err != nil {
			return nil, err
		}
		return &Keyring{key: key, source: "env:" + DataKeyEnv}, nil
	}

	path := strings.TrimSpace(os.Getenv(DataKeyFileEnv))
	if path == "" {
		path = DefaultDataKeyFile
	}
	if raw, err := os.ReadFile(path); err == nil {
		key, derr := decodeKeyFile(string(raw))
		if derr != nil {
			return nil, fmt.Errorf("secure: 读取密钥文件 %s 失败: %w", path, derr)
		}
		return &Keyring{key: key, source: "file:" + path}, nil
	} else if !os.IsNotExist(err) {
		return nil, fmt.Errorf("secure: 读取密钥文件 %s 失败: %w", path, err)
	}

	// 兼容旧版本默认路径（工作目录下的 data/.data_key）：存在则直接沿用，
	// 避免升级后换目录导致已加密的历史数据无法解密。
	if path != DefaultDataKeyFile {
		if raw, err := os.ReadFile(DefaultDataKeyFile); err == nil {
			if key, derr := decodeKeyFile(string(raw)); derr == nil {
				return &Keyring{key: key, source: "file:" + DefaultDataKeyFile}, nil
			}
		}
	}

	// 首次启动：生成并落盘
	key := make([]byte, keySize)
	if _, err := rand.Read(key); err != nil {
		return nil, err
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return nil, fmt.Errorf("secure: 创建密钥目录失败: %w", err)
	}
	content := base64.StdEncoding.EncodeToString(key)
	if err := os.WriteFile(path, []byte(content), 0o600); err != nil {
		return nil, fmt.Errorf("secure: 写入密钥文件失败: %w", err)
	}
	return &Keyring{key: key, source: "generated:" + path}, nil
}

// deriveKey 把任意长度的密钥材料派生为 32 字节密钥。
// 已经是 32 字节 hex / base64 的输入按原值使用，其余走 SHA-256（带域名分离）。
func deriveKey(material []byte) ([]byte, error) {
	s := strings.TrimSpace(string(material))
	if b, err := hex.DecodeString(s); err == nil && len(b) == keySize {
		return b, nil
	}
	if b, err := base64.StdEncoding.DecodeString(s); err == nil && len(b) == keySize {
		return b, nil
	}
	if b, err := base64.RawStdEncoding.DecodeString(s); err == nil && len(b) == keySize {
		return b, nil
	}
	if s == "" {
		return nil, errors.New("secure: 密钥材料为空")
	}
	h := sha256.Sum256(append([]byte("stickykee-atrest-v1|"), s...))
	return h[:], nil
}

func decodeKeyFile(raw string) ([]byte, error) {
	return deriveKey([]byte(strings.TrimSpace(raw)))
}

// SealText 加密字符串，返回 "v1:" + base64(nonce||ciphertext||tag)。
func (k *Keyring) SealText(plain string) (string, error) {
	if !k.Ready() {
		return "", ErrKeyringUnavailable
	}
	blob, err := Seal(k.key, []byte(plain))
	if err != nil {
		return "", err
	}
	return sealedTextPrefix + base64.StdEncoding.EncodeToString(blob), nil
}

// OpenText 解密 SealText 的产物。前缀或认证标签不匹配都会返回错误（不返回半截明文）。
func (k *Keyring) OpenText(sealed string) (string, error) {
	if !k.Ready() {
		return "", ErrKeyringUnavailable
	}
	s := strings.TrimSpace(sealed)
	if !strings.HasPrefix(s, sealedTextPrefix) {
		return "", errors.New("secure: 不是受支持的密文格式")
	}
	blob, err := base64.StdEncoding.DecodeString(strings.TrimPrefix(s, sealedTextPrefix))
	if err != nil {
		return "", err
	}
	plain, err := Open(k.key, blob)
	if err != nil {
		return "", err
	}
	return string(plain), nil
}

// SecretFingerprint 返回凭据的不可逆指纹（前 8 位 hex），用于日志与审计比对，
// 既能在排查时确认「是不是同一份凭据」，又不会泄露任何原文。
func SecretFingerprint(secret string) string {
	if secret == "" {
		return ""
	}
	sum := sha256.Sum256([]byte(secret))
	return hex.EncodeToString(sum[:4])
}
