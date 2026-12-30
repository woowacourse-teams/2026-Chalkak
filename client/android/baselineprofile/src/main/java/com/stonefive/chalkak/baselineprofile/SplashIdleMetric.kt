package com.stonefive.chalkak.baselineprofile

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.traceprocessor.TraceProcessor

/**
 * 스플래시가 서버를 기다리는 동안 메인 스레드가 쉰 시간.
 * 대기 구간에도 화면을 만드는 일이 섞여 있어서, 구간 전체가 아니라 쉰 시간만 시작 시간에서 뺀다.
 */
@OptIn(ExperimentalMetricApi::class)
internal class SplashIdleMetric : TraceMetric() {
    override fun getMeasurements(
        captureInfo: CaptureInfo,
        traceSession: TraceProcessor.Session,
    ): List<Measurement> {
        val idleMillis = traceSession
            .query(
                """
                SELECT IFNULL(SUM(
                    MIN(state.ts + state.dur, wait.ts + wait.dur) - MAX(state.ts, wait.ts)
                ), 0) / 1e6 AS idle_ms
                FROM slice AS wait
                JOIN process_track ON wait.track_id = process_track.id
                JOIN process USING (upid)
                JOIN thread ON thread.upid = process.upid AND thread.is_main_thread = 1
                JOIN thread_state AS state ON state.utid = thread.utid
                    AND state.ts < wait.ts + wait.dur
                    AND state.ts + state.dur > wait.ts
                WHERE wait.name GLOB 'splash:*'
                    AND process.name = '${captureInfo.targetPackageName}'
                    AND state.state = 'S'
                """.trimIndent(),
            ).first()
            .double("idle_ms")
        return listOf(Measurement("splashIdleMs", idleMillis))
    }
}
