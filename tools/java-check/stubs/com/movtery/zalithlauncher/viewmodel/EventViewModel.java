package com.movtery.zalithlauncher.viewmodel;
import androidx.lifecycle.ViewModel; import com.movtery.zalithlauncher.game.version.installed.Version;
public final class EventViewModel extends ViewModel {
 public final void sendEvent(Event event){}
 public interface Event {
  interface Game extends Event { final class KeyHandle implements Game { public KeyHandle(boolean h){} } }
  interface Launch extends Event {
   final class Game implements Launch { public Game(Version v){} }
   final class PlayServer implements Launch { public PlayServer(Version version, String address){} } } } }
