// Media keys, Control Centre and lock screen on macOS (the Mac counterpart of MPRIS).
// Plain C functions, called from MacMedia.kt through JNA. Built by desktop/packaging/mac/fetch-deps.sh.
#import <AppKit/AppKit.h>
#import <MediaPlayer/MediaPlayer.h>

// Keep in sync with MacMedia.kt.
enum { CMD_PLAY = 0, CMD_PAUSE, CMD_TOGGLE, CMD_NEXT, CMD_PREVIOUS, CMD_SEEK, CMD_STOP };

typedef void (*resona_command_cb)(int command, double value);

static resona_command_cb callback = NULL;
static NSString *artworkUrl = nil;
static MPMediaItemArtwork *artwork = nil;

static void add(MPRemoteCommand *command, int code) {
    command.enabled = YES;
    [command addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent *event) {
        double value = 0;
        if ([event isKindOfClass:[MPChangePlaybackPositionCommandEvent class]]) {
            value = ((MPChangePlaybackPositionCommandEvent *)event).positionTime;
        }
        if (callback) callback(code, value);
        return MPRemoteCommandHandlerStatusSuccess;
    }];
}

void resona_np_start(resona_command_cb cb) {
    dispatch_async(dispatch_get_main_queue(), ^{
        callback = cb;
        MPRemoteCommandCenter *center = [MPRemoteCommandCenter sharedCommandCenter];
        add(center.playCommand, CMD_PLAY);
        add(center.pauseCommand, CMD_PAUSE);
        add(center.togglePlayPauseCommand, CMD_TOGGLE);
        add(center.nextTrackCommand, CMD_NEXT);
        add(center.previousTrackCommand, CMD_PREVIOUS);
        add(center.changePlaybackPositionCommand, CMD_SEEK);
        add(center.stopCommand, CMD_STOP);
    });
}

static NSString *str(const char *s) {
    return s ? [NSString stringWithUTF8String:s] : nil;
}

static void loadArtwork(NSString *url) {
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_UTILITY, 0), ^{
        NSData *data = [NSData dataWithContentsOfURL:[NSURL URLWithString:url]];
        NSImage *image = data ? [[NSImage alloc] initWithData:data] : nil;
        if (!image || image.size.width <= 0) return;
        MPMediaItemArtwork *art = [[MPMediaItemArtwork alloc] initWithBoundsSize:image.size
                                                                  requestHandler:^NSImage *(CGSize size) { return image; }];
        dispatch_async(dispatch_get_main_queue(), ^{
            if (![url isEqualToString:artworkUrl]) return; // the song changed meanwhile
            artwork = art;
            MPNowPlayingInfoCenter *center = [MPNowPlayingInfoCenter defaultCenter];
            NSMutableDictionary *info = [center.nowPlayingInfo mutableCopy];
            if (!info) return;
            info[MPMediaItemPropertyArtwork] = art;
            center.nowPlayingInfo = info;
        });
    });
}

// title == NULL: nothing is loaded.
void resona_np_update(const char *title, const char *artist, const char *album, const char *cover,
                      double duration, double position, double rate) {
    NSString *t = str(title), *a = str(artist), *al = str(album), *c = str(cover);
    dispatch_async(dispatch_get_main_queue(), ^{
        MPNowPlayingInfoCenter *center = [MPNowPlayingInfoCenter defaultCenter];
        if (!t) {
            artworkUrl = nil;
            artwork = nil;
            center.nowPlayingInfo = nil;
            center.playbackState = MPNowPlayingPlaybackStateStopped;
            return;
        }
        NSMutableDictionary *info = [NSMutableDictionary dictionary];
        info[MPMediaItemPropertyTitle] = t;
        if (a) info[MPMediaItemPropertyArtist] = a;
        if (al) info[MPMediaItemPropertyAlbumTitle] = al;
        if (duration > 0) info[MPMediaItemPropertyPlaybackDuration] = @(duration);
        info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = @(position);
        info[MPNowPlayingInfoPropertyPlaybackRate] = @(rate);
        info[MPNowPlayingInfoPropertyMediaType] = @(MPNowPlayingInfoMediaTypeAudio);
        BOOL sameCover = c == artworkUrl || [c isEqualToString:artworkUrl];
        if (!sameCover) {
            artworkUrl = c;
            artwork = nil;
            if (c) loadArtwork(c);
        }
        if (artwork) info[MPMediaItemPropertyArtwork] = artwork;
        center.nowPlayingInfo = info;
        center.playbackState = rate > 0 ? MPNowPlayingPlaybackStatePlaying : MPNowPlayingPlaybackStatePaused;
    });
}
