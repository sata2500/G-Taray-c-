/** Uygulamadan gelen ayarlar. [off]: karartmanın kapatıldığı siteler ("www." olmadan). */
export interface Config {
    on: boolean;
    brightness: number;
    contrast: number;
    sepia: number;
    black: boolean;
    dimImages: boolean;
    off: string[];
}

export function hostOff(config: Config, url: string): boolean {
    let host: string;
    try {
        host = new URL(url).hostname.replace(/^www\./, '');
    } catch {
        return false;
    }
    return config.off.some((site) => host === site || host.endsWith(`.${site}`));
}
