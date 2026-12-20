/**
  ******************************************************************************
  * @file    startup_stm32f10x_md.s
  * @brief   STM32F10x Medium Density startup for GNU Arm Embedded (arm-none-eabi-gcc)
  *
  *  与 Keil 版 startup_stm32f10x_md.s 的向量表一一对应 (STM32F103C8, 64KB Flash):
  *    16 个 Cortex-M3 异常 + 43 个外设中断 = 59 个向量 (0xEC 字节)
  *
  *  差别仅在启动流程:
  *    Keil  : Reset_Handler -> SystemInit -> __main (库初始化) -> main
  *    GCC   : Reset_Handler -> .data 搬运 -> .bss 清零 -> SystemInit
  *            -> __libc_init_array -> main
  ******************************************************************************
  */
    .syntax unified
    .cpu cortex-m3
    .fpu softvfp
    .thumb

    .global  g_pfnVectors
    .global  Default_Handler

/* ------------------------------------------------------------------ 向量表 */
    .section .isr_vector,"a",%progbits
    .type    g_pfnVectors, %object
g_pfnVectors:
    .word    _estack                      /* Top of Stack                 */
    .word    Reset_Handler                /* Reset Handler                */
    .word    NMI_Handler                  /* NMI Handler                  */
    .word    HardFault_Handler            /* Hard Fault Handler           */
    .word    MemManage_Handler            /* MPU Fault Handler            */
    .word    BusFault_Handler             /* Bus Fault Handler            */
    .word    UsageFault_Handler           /* Usage Fault Handler          */
    .word    0                            /* Reserved                     */
    .word    0                            /* Reserved                     */
    .word    0                            /* Reserved                     */
    .word    0                            /* Reserved                     */
    .word    SVC_Handler                  /* SVCall Handler               */
    .word    DebugMon_Handler             /* Debug Monitor Handler        */
    .word    0                            /* Reserved                     */
    .word    PendSV_Handler               /* PendSV Handler               */
    .word    SysTick_Handler              /* SysTick Handler              */

    /* External Interrupts */
    .word    WWDG_IRQHandler              /* Window Watchdog              */
    .word    PVD_IRQHandler               /* PVD through EXTI Line detect */
    .word    TAMPER_IRQHandler            /* Tamper                       */
    .word    RTC_IRQHandler               /* RTC                          */
    .word    FLASH_IRQHandler             /* Flash                        */
    .word    RCC_IRQHandler               /* RCC                          */
    .word    EXTI0_IRQHandler             /* EXTI Line 0                  */
    .word    EXTI1_IRQHandler             /* EXTI Line 1                  */
    .word    EXTI2_IRQHandler             /* EXTI Line 2                  */
    .word    EXTI3_IRQHandler             /* EXTI Line 3                  */
    .word    EXTI4_IRQHandler             /* EXTI Line 4                  */
    .word    DMA1_Channel1_IRQHandler     /* DMA1 Channel 1               */
    .word    DMA1_Channel2_IRQHandler     /* DMA1 Channel 2               */
    .word    DMA1_Channel3_IRQHandler     /* DMA1 Channel 3               */
    .word    DMA1_Channel4_IRQHandler     /* DMA1 Channel 4               */
    .word    DMA1_Channel5_IRQHandler     /* DMA1 Channel 5               */
    .word    DMA1_Channel6_IRQHandler     /* DMA1 Channel 6               */
    .word    DMA1_Channel7_IRQHandler     /* DMA1 Channel 7               */
    .word    ADC1_2_IRQHandler            /* ADC1_2                       */
    .word    USB_HP_CAN1_TX_IRQHandler     /* USB High Priority / CAN1 TX  */
    .word    USB_LP_CAN1_RX0_IRQHandler    /* USB Low Priority / CAN1 RX0  */
    .word    CAN1_RX1_IRQHandler           /* CAN1 RX1                     */
    .word    CAN1_SCE_IRQHandler            /* CAN1 SCE                     */
    .word    EXTI9_5_IRQHandler            /* EXTI Line 9..5               */
    .word    TIM1_BRK_IRQHandler           /* TIM1 Break                   */
    .word    TIM1_UP_IRQHandler            /* TIM1 Update                  */
    .word    TIM1_TRG_COM_IRQHandler       /* TIM1 Trigger and Commutation */
    .word    TIM1_CC_IRQHandler            /* TIM1 Capture Compare         */
    .word    TIM2_IRQHandler               /* TIM2                         */
    .word    TIM3_IRQHandler               /* TIM3                         */
    .word    TIM4_IRQHandler               /* TIM4                         */
    .word    I2C1_EV_IRQHandler            /* I2C1 Event                   */
    .word    I2C1_ER_IRQHandler            /* I2C1 Error                   */
    .word    I2C2_EV_IRQHandler            /* I2C2 Event                   */
    .word    I2C2_ER_IRQHandler            /* I2C2 Error                   */
    .word    SPI1_IRQHandler               /* SPI1                         */
    .word    SPI2_IRQHandler               /* SPI2                         */
    .word    USART1_IRQHandler             /* USART1                       */
    .word    USART2_IRQHandler             /* USART2                       */
    .word    USART3_IRQHandler             /* USART3                       */
    .word    EXTI15_10_IRQHandler          /* EXTI Line 15..10             */
    .word    RTCAlarm_IRQHandler           /* RTC Alarm through EXTI Line  */
    .word    USBWakeUp_IRQHandler          /* USB Wakeup from suspend      */
    .size    g_pfnVectors, .-g_pfnVectors

/* ------------------------------------------------------------ 复位入口 */
    .text
    .thumb_func
    .type    Reset_Handler, %function
    .global  Reset_Handler
Reset_Handler:
/* 1. 把 .data 的初值从 Flash 复制到 RAM */
    ldr      r0, =_sdata
    ldr      r1, =_edata
    ldr      r2, =_sidata
    movs     r3, #0
    b        2f
1:
    ldr      r4, [r2, r3]
    str      r4, [r0, r3]
    adds     r3, r3, #4
2:
    adds     r4, r0, r3
    cmp      r4, r1
    bcc      1b

/* 2. .bss 清零 */
    ldr      r0, =_sbss
    ldr      r1, =_ebss
    movs     r3, #0
    b        4f
3:
    str      r3, [r0]
    adds     r0, r0, #4
4:
    cmp      r0, r1
    bcc      3b

/* 3. 系统时钟初始化 (SystemInit 内部会设置 SCB->VTOR) */
    bl       SystemInit

/* 4. C 库初始化 (调用 .init_array 里的构造函数, 本项目为空) */
    bl       __libc_init_array

/* 5. 进入 main */
    bl       main
    b        .

    .size    Reset_Handler, .-Reset_Handler

/* --------------------------------------------------------- 默认中断处理 */
    .section .text.Default_Handler,"ax",%progbits
    .type    Default_Handler, %function
    .thumb_func
Default_Handler:
    b        .
    .size    Default_Handler, .-Default_Handler

/* ------------------------------------------------------------------------
 * newlib 的 __libc_init_array() 会调用 _init/_fini。
 * 这里不用 crt0/crti (链接时加了 -nostartfiles), 所以自己提供空实现,
 * 否则链接会报 undefined reference to `_init'。
 * ---------------------------------------------------------------------- */
    .section .init,"ax",%progbits
    .thumb_func
    .global  _init
    .type    _init, %function
_init:
    bx       lr
    .size    _init, .-_init

    .section .fini,"ax",%progbits
    .thumb_func
    .global  _fini
    .type    _fini, %function
_fini:
    bx       lr
    .size    _fini, .-_fini

/* ------------------------------------------------------------ 弱定义 */
    .weak    NMI_Handler
    .thumb_set NMI_Handler, Default_Handler
    .weak    HardFault_Handler
    .thumb_set HardFault_Handler, Default_Handler
    .weak    MemManage_Handler
    .thumb_set MemManage_Handler, Default_Handler
    .weak    BusFault_Handler
    .thumb_set BusFault_Handler, Default_Handler
    .weak    UsageFault_Handler
    .thumb_set UsageFault_Handler, Default_Handler
    .weak    SVC_Handler
    .thumb_set SVC_Handler, Default_Handler
    .weak    DebugMon_Handler
    .thumb_set DebugMon_Handler, Default_Handler
    .weak    PendSV_Handler
    .thumb_set PendSV_Handler, Default_Handler
    .weak    SysTick_Handler
    .thumb_set SysTick_Handler, Default_Handler
    .weak    WWDG_IRQHandler
    .thumb_set WWDG_IRQHandler, Default_Handler
    .weak    PVD_IRQHandler
    .thumb_set PVD_IRQHandler, Default_Handler
    .weak    TAMPER_IRQHandler
    .thumb_set TAMPER_IRQHandler, Default_Handler
    .weak    RTC_IRQHandler
    .thumb_set RTC_IRQHandler, Default_Handler
    .weak    FLASH_IRQHandler
    .thumb_set FLASH_IRQHandler, Default_Handler
    .weak    RCC_IRQHandler
    .thumb_set RCC_IRQHandler, Default_Handler
    .weak    EXTI0_IRQHandler
    .thumb_set EXTI0_IRQHandler, Default_Handler
    .weak    EXTI1_IRQHandler
    .thumb_set EXTI1_IRQHandler, Default_Handler
    .weak    EXTI2_IRQHandler
    .thumb_set EXTI2_IRQHandler, Default_Handler
    .weak    EXTI3_IRQHandler
    .thumb_set EXTI3_IRQHandler, Default_Handler
    .weak    EXTI4_IRQHandler
    .thumb_set EXTI4_IRQHandler, Default_Handler
    .weak    DMA1_Channel1_IRQHandler
    .thumb_set DMA1_Channel1_IRQHandler, Default_Handler
    .weak    DMA1_Channel2_IRQHandler
    .thumb_set DMA1_Channel2_IRQHandler, Default_Handler
    .weak    DMA1_Channel3_IRQHandler
    .thumb_set DMA1_Channel3_IRQHandler, Default_Handler
    .weak    DMA1_Channel4_IRQHandler
    .thumb_set DMA1_Channel4_IRQHandler, Default_Handler
    .weak    DMA1_Channel5_IRQHandler
    .thumb_set DMA1_Channel5_IRQHandler, Default_Handler
    .weak    DMA1_Channel6_IRQHandler
    .thumb_set DMA1_Channel6_IRQHandler, Default_Handler
    .weak    DMA1_Channel7_IRQHandler
    .thumb_set DMA1_Channel7_IRQHandler, Default_Handler
    .weak    ADC1_2_IRQHandler
    .thumb_set ADC1_2_IRQHandler, Default_Handler
    .weak    USB_HP_CAN1_TX_IRQHandler
    .thumb_set USB_HP_CAN1_TX_IRQHandler, Default_Handler
    .weak    USB_LP_CAN1_RX0_IRQHandler
    .thumb_set USB_LP_CAN1_RX0_IRQHandler, Default_Handler
    .weak    CAN1_RX1_IRQHandler
    .thumb_set CAN1_RX1_IRQHandler, Default_Handler
    .weak    CAN1_SCE_IRQHandler
    .thumb_set CAN1_SCE_IRQHandler, Default_Handler
    .weak    EXTI9_5_IRQHandler
    .thumb_set EXTI9_5_IRQHandler, Default_Handler
    .weak    TIM1_BRK_IRQHandler
    .thumb_set TIM1_BRK_IRQHandler, Default_Handler
    .weak    TIM1_UP_IRQHandler
    .thumb_set TIM1_UP_IRQHandler, Default_Handler
    .weak    TIM1_TRG_COM_IRQHandler
    .thumb_set TIM1_TRG_COM_IRQHandler, Default_Handler
    .weak    TIM1_CC_IRQHandler
    .thumb_set TIM1_CC_IRQHandler, Default_Handler
    .weak    TIM2_IRQHandler
    .thumb_set TIM2_IRQHandler, Default_Handler
    .weak    TIM3_IRQHandler
    .thumb_set TIM3_IRQHandler, Default_Handler
    .weak    TIM4_IRQHandler
    .thumb_set TIM4_IRQHandler, Default_Handler
    .weak    I2C1_EV_IRQHandler
    .thumb_set I2C1_EV_IRQHandler, Default_Handler
    .weak    I2C1_ER_IRQHandler
    .thumb_set I2C1_ER_IRQHandler, Default_Handler
    .weak    I2C2_EV_IRQHandler
    .thumb_set I2C2_EV_IRQHandler, Default_Handler
    .weak    I2C2_ER_IRQHandler
    .thumb_set I2C2_ER_IRQHandler, Default_Handler
    .weak    SPI1_IRQHandler
    .thumb_set SPI1_IRQHandler, Default_Handler
    .weak    SPI2_IRQHandler
    .thumb_set SPI2_IRQHandler, Default_Handler
    .weak    USART1_IRQHandler
    .thumb_set USART1_IRQHandler, Default_Handler
    .weak    USART2_IRQHandler
    .thumb_set USART2_IRQHandler, Default_Handler
    .weak    USART3_IRQHandler
    .thumb_set USART3_IRQHandler, Default_Handler
    .weak    EXTI15_10_IRQHandler
    .thumb_set EXTI15_10_IRQHandler, Default_Handler
    .weak    RTCAlarm_IRQHandler
    .thumb_set RTCAlarm_IRQHandler, Default_Handler
    .weak    USBWakeUp_IRQHandler
    .thumb_set USBWakeUp_IRQHandler, Default_Handler
