#include "main.h"

/* 原 main.c 的全局调试标志；最小 USB 对照固件固定关闭。 */
u8 debugMode = 0;

/* 仅运行 ST 官方 USB FS / MSC 栈，用于验证替换 MCU 的 Bulk-IN。 */
int main(void)
{
    GPIO_InitTypeDef gpio;

    NVIC_PriorityGroupConfig(NVIC_PriorityGroup_2);

    /* 本板 PA9 控制 USB D+ 1.5k 上拉，高电平接入；不初始化其他外设。 */
    RCC_APB2PeriphClockCmd(RCC_APB2Periph_GPIOA, ENABLE);
    gpio.GPIO_Pin = GPIO_Pin_9;
    gpio.GPIO_Speed = GPIO_Speed_2MHz;
    gpio.GPIO_Mode = GPIO_Mode_Out_PP;
    GPIO_Init(GPIOA, &gpio);
    GPIO_ResetBits(GPIOA, GPIO_Pin_9);

    /* 先断开 D+，确保主机对本次参考固件重新发起总线复位和枚举。 */
    delay_init();
    delay_ms(500);

    Set_USBClock();
    USB_Interrupts_Config();
    USB_Init();
    GPIO_SetBits(GPIOA, GPIO_Pin_9);
    while (1) {
        static const u8 usb_tx_test[] = "USBFS_BULK_IN_OK";
        delay_ms(500);
        UserToPMABufferCopy((u8 *)usb_tx_test, ENDP4_TXADDR, sizeof(usb_tx_test));
        SetEPTxCount(ENDP4, sizeof(usb_tx_test));
        SetEPTxStatus(ENDP4, EP_TX_VALID);
    }
}
