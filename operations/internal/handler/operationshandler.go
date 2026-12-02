// Code scaffolded by goctl. Safe to edit.
// goctl 1.11.0

package handler

import (
	"net/http"

	"github.com/gja000/operations/operations/internal/logic"
	"github.com/gja000/operations/operations/internal/svc"
	"github.com/gja000/operations/operations/internal/types"
	"github.com/zeromicro/go-zero/rest/httpx"
)

func OperationsHandler(svcCtx *svc.ServiceContext) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		var req types.Request
		if err := httpx.Parse(r, &req); err != nil {
			httpx.ErrorCtx(r.Context(), w, err)
			return
		}

		l := logic.NewOperationsLogic(r.Context(), svcCtx)
		resp, err := l.Operations(&req)
		if err != nil {
			httpx.ErrorCtx(r.Context(), w, err)
		} else {
			httpx.OkJsonCtx(r.Context(), w, resp)
		}
	}
}
