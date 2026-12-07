// Gencerts 生成本地联调用的自签 CA 与双向 TLS 证书（FR-CE-10，§8.3）。
//
// 用途：ASM-011 证书体系未定前，用自签 CA 打通「探针 ↔ 网关 ↔ Java」的双向认证链路，
// 让 mTLS 代码路径可以被真实执行与验证，而不是停留在「配好了但没跑过」。
//
// 用法：
//
//	go run ./cmd/gencerts -out certs
//
// 产物：ca.crt/ca.key、server.crt/server.key、client.crt/client.key。
// 安全提示：开发用自签材料，私钥落盘，禁止用于任何生产环境；
// 生产证书须由 ASM-011 确定的签发体系提供。
package main

import (
	"flag"
	"fmt"
	"os"

	"github.com/gja000/operations/server/internal/tlsutil"
)

func main() {
	out := flag.String("out", "certs", "证书输出目录")
	days := flag.Int("days", 365, "有效期（天）")
	hosts := flag.String("hosts", "localhost", "服务端证书额外包含的主机名或 IP（逗号分隔）")
	flag.Parse()

	if err := tlsutil.Generate(*out, *days, *hosts); err != nil {
		fmt.Fprintf(os.Stderr, "生成失败: %v\n", err)
		os.Exit(1)
	}
	fmt.Printf("已生成到 %s：ca.crt/ca.key、server.crt/server.key、client.crt/client.key\n", *out)
	fmt.Println("提示：自签材料仅用于本地联调，生产证书须按 ASM-011 确定体系签发。")
}
