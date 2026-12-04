package com.stonefive.chalkak

import androidx.activity.ComponentActivity
import dagger.hilt.android.AndroidEntryPoint

/**
 * 계측 테스트 전용 빈 Activity. 스플래시가 없는 빈 화면에 테스트가 직접 setContent한다.
 * ChalkakNavHost 안의 hiltViewModel()은 Hilt Activity에서만 동작해서, 기본 ComponentActivity 대신 이것을 쓴다(#1088).
 */
@AndroidEntryPoint
class HiltComposeTestActivity : ComponentActivity()
