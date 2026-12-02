// Code scaffolded by goctl. Safe to edit.
// goctl 1.11.0

package logic

import (
	"context"

	"github.com/gja000/operations/internal/svc"
	"github.com/gja000/operations/internal/types"

	"github.com/zeromicro/go-zero/core/logx"
)

type OperationsLogic struct {
	logx.Logger
	ctx    context.Context
	svcCtx *svc.ServiceContext
}

func NewOperationsLogic(ctx context.Context, svcCtx *svc.ServiceContext) *OperationsLogic {
	return &OperationsLogic{
		Logger: logx.WithContext(ctx),
		ctx:    ctx,
		svcCtx: svcCtx,
	}
}

func (l *OperationsLogic) Operations(req *types.Request) (resp *types.Response, err error) {
	l.Logger.Infof("receive request, name=%s", req.Name)

	return &types.Response{
		Message: "hello " + req.Name,
	}, nil
}
