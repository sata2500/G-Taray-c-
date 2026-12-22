module gtarayici/ovpnbridge

go 1.26.0

// Yamalı Go: standart kitaplığın (TLS, net/http) güvenlik düzeltmeleri çekirdeklere de girsin.
toolchain go1.26.12

require (
	golang.org/x/sys v0.51.0
	golang.zx2c4.com/wireguard v0.0.0-20261024220952-b3bc704ef0ee
)

require (
	github.com/google/btree v1.1.2 // indirect
	golang.org/x/net v0.65.0 // indirect
	golang.org/x/time v0.7.0 // indirect
	golang.zx2c4.com/wintun v0.0.0-20230126152724-0fa3db229ce2 // indirect
	gvisor.dev/gvisor v0.0.0-20250503011706-39ed1f5ac29c // indirect
)
