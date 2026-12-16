package com.qinhu.oasis.tourism.service;

import com.qinhu.oasis.tourism.dto.BookSpotReq;
import com.qinhu.oasis.tourism.dto.ParkingOccupantVO;
import com.qinhu.oasis.tourism.dto.ParkingSpotVO;
import com.qinhu.oasis.tourism.dto.ZoneVO;

import java.util.List;

/**
 * 车位预约业务服务接口
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
public interface ParkingService {

    /**
     * 查询所有停车区域（给 detail 页渲染区域 Tab）
     *
     * @return 停车区域列表
     */
    List<ZoneVO> listZones();

    /**
     * 查询某区域所有车位的实时状态（给前端渲染可视化布局）
     *
     * @param zoneId 区域ID
     * @return 车位VO列表
     */
    List<ParkingSpotVO> getZoneSpots(Long zoneId);

    /**
     * 预约某个具体车位（选位预约）
     *
     * @param req  预约请求（车位ID+车牌+时长）
     * @param userId 当前登录用户ID
     * @return 预约车位VO
     */
    ParkingSpotVO bookSpot(BookSpotReq req, Long userId);

    /**
     * 自助结算离场（点击已占用/超时车位）
     *
     * @param spotId 车位ID
     * @param userId  当前登录用户ID
     * @return 费用明细VO
     */
    ParkingSpotVO settleSpot(Long spotId, Long userId);

    /**
     * 查询车位占用者详情（管理员专用）
     * <p>返回占用者个人身份信息，因此调用方必须已校验管理员权限。</p>
     *
     * @param spotId 车位 ID
     * @return 占用者详情（含车主身份、停车信息、关联订单）
     * @throws com.qinhu.oasis.common.exception.BizException 车位不存在、空闲、无占用者或占用者已不存在时
     */
    ParkingOccupantVO getSpotOccupant(Long spotId);
}
