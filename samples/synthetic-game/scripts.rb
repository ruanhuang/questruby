# Synthetic sample game for QuestRuby, written from scratch for this
# project (Apache-2.0). It simulates the structure of a default
# RGSS 1/2/3 game -- title scene, tile map with events, menu, a
# turn-based battle, save/load, RPG::* database files, an
# RTP-only picture, shop/equip/status scenes, looping BGM/BGS audio
# state, weather/fog/screen effects, an autonomous event move
# route with a conditional branch, a show/move/erase
# picture, a battle animation with damage/blink, a parallel
# common event gated by a switch, a balloon icon with a
# countdown timer HUD, party followers trailing the leader
# and boarding a boat vehicle, screen shake with a colour-tone
# change and map scroll, a name-input window driven by held-key
# repeat and diagonal input, a freeze/transition with a
# window opening and closing over gradient/blit contents, a
# wave/bush sprite over hue-shifted and blurred bitmaps,
# a scrolling parallax plane in its own viewport, font
# defaults with a resized data table, a tilemap with
# autotiles/priorities scrolling in its own viewport,
# colour/tone/rect value objects, a transformed sprite with
# cropped src_rect/flash/dup, window metrics with
# windowskin text colours, and an 1800-frame soak scene
# -- without
# any proprietary script,
# RTP, font, or game data. The test harness packages this file as a
# Data/Scripts.rxdata/.rvdata/.rvdata2 bundle, writes a synthetic
# Data/Map001, feeds scripted input through QuestRuby.input_source,
# and boots it through QuestRuby::Boot.load_game_scripts, so the
# whole flow runs on the real boot path on host and emulator.
# SampleGame.result is a bitmask of the stages that completed.

module SampleGame
  class Actor
    attr_accessor :name, :hp, :max_hp, :atk, :level, :exp, :gold,
      :inventory, :weapon_name, :weapon_atk
    def initialize
      @name = 'Hero'; @max_hp = 50; @hp = 50; @atk = 12
      @level = 1; @exp = 0; @gold = 0
      @inventory = {}; @weapon_name = nil; @weapon_atk = 0
    end
    def gain_exp(amount)
      @exp += amount
      if @exp >= 20 && @level == 1
        @level = 2; @max_hp += 10; @hp += 10; @atk += 3
      end
    end
    def effective_atk; @atk + @weapon_atk; end
    def to_h
      { 'name' => @name, 'hp' => @hp, 'max_hp' => @max_hp,
        'atk' => @atk, 'level' => @level, 'exp' => @exp,
        'gold' => @gold, 'inventory' => @inventory,
        'weapon_name' => @weapon_name,
        'weapon_atk' => @weapon_atk }
    end
    def self.from_h(h)
      a = new
      a.name = h['name']; a.hp = h['hp']; a.max_hp = h['max_hp']
      a.atk = h['atk']; a.level = h['level']; a.exp = h['exp']
      a.gold = h['gold']; a.inventory = h['inventory'] || {}
      a.weapon_name = h['weapon_name']
      a.weapon_atk = h['weapon_atk'] || 0; a
    end
  end

  class << self
    attr_reader :result, :actor, :player_x, :player_y, :log,
      :switches, :variables
    def mark(bit); @result |= bit; end
    def frame
      Input.update
      Graphics.update
      @frames += 1
      raise RGSSError, 'sample game frame cap' if @frames > 4000
    end
    def window_with_text(x, y, w, h, lines)
      win = Window.new(x, y, w, h)
      win.contents = Bitmap.new([w - 32, 32].max, [h - 32, 32].max)
      lines.each_with_index do |line, i|
        win.contents.draw_text(0, i * 24, w - 32, 24, line)
      end
      win
    end
    def run(root)
      @result = 0; @frames = 0; @log = []
      @actor = Actor.new
      @player_x = 1; @player_y = 1
      @chest_open = false; @enemy_defeated = false
      @switches = [false, false, false, false]
      @variables = [0, 0, 0, 0]
      RPG::BGM.new('Field', 80, 100).play
      scene_title
      map = load_data(File.join(root, 'Data', 'Map001'))
      mark(1) if map['width'] == 10 && map['tiles'].is_a?(Table)
      scene_map(map)
      mark(64) if @actor.level == 2 && @actor.gold == 45 &&
        @player_x == 5 && @player_y == 1
      scene_transfer(root)
      scene_message_choice
      scene_menu(root)
      mark(512) if @switches[1] && @switches[2] &&
        @variables[1] == 15 && @variables[2] == 3
      scene_data(root)
      scene_shop
      scene_equip
      scene_status
      scene_audio
      scene_weather
      scene_event_route
      scene_picture
      scene_animation
      scene_common_event
      scene_balloon_timer
      scene_followers_vehicle
      scene_screen_effects
      scene_name_input
      scene_transition_window
      scene_wave_bitmap
      scene_cache
      scene_database(root)
      scene_parallax
      scene_font_table
      scene_tilemap_scroll
      scene_value_objects
      scene_sprite_transform
      scene_window_metrics
      scene_audio_direct
      scene_soak
      @log << 'done'
      @result
    end
    def scene_title
      win = window_with_text(120, 140, 280, 120,
        ['QuestRuby Sample', 'New Game', 'Continue'])
      win.cursor_rect = Rect.new(0, 24, 200, 24)
      loop do
        frame
        if Input.trigger?(Input::C)
          mark(2)
          break
        end
      end
      win.dispose
    end
    def passable?(map, x, y)
      return false if x < 0 || y < 0 || x >= map['width'] ||
        y >= map['height']
      map['pass'][y * map['width'] + x] == 1
    end
    def scene_map(map)
      tilemap = Tilemap.new
      tilemap.tileset = Bitmap.new(256, 256)
      tilemap.map_data = map['tiles']
      player = Sprite.new
      player.bitmap = Bitmap.new(32, 32)
      player.bitmap.fill_rect(0, 0, 32, 32, Color.new(200, 60, 60))
      loop do
        frame
        player.x = @player_x * 32; player.y = @player_y * 32
        player.update
        if Input.trigger?(Input::B)
          mark(32) if @enemy_defeated
          break
        end
        dx = 0; dy = 0
        case Input.dir4
        when Input::DOWN then dy = 1
        when Input::LEFT then dx = -1
        when Input::RIGHT then dx = 1
        when Input::UP then dy = -1
        end
        next if dx == 0 && dy == 0
        nx = @player_x + dx; ny = @player_y + dy
        next unless passable?(map, nx, ny)
        @player_x = nx; @player_y = ny
        mark(4) if @player_x >= 2
        if @player_x == 3 && @player_y == 1 && !@chest_open
          @chest_open = true
          @switches[1] = true
          @variables[1] += 15
          @actor.gold += 15
          RPG::SE.new('Chest', 90, 100).play
          mark(8)
        end
        if @player_x == 5 && @player_y == 1 && !@enemy_defeated
          scene_battle
          @enemy_defeated = true
        end
      end
      player.dispose
      tilemap.dispose
    end
    def scene_battle
      enemy_hp = 30; enemy_atk = 4; turns = 0
      win = window_with_text(40, 280, 360, 110,
        ['Slime appeared!', 'Attack'])
      loop do
        frame
        next unless Input.trigger?(Input::C)
        turns += 1
        enemy_hp -= @actor.atk
        RPG::SE.new('Hit', 90, 100).play
        if enemy_hp <= 0
          @switches[2] = true
          @variables[2] = turns
          @actor.gain_exp(25)
          @actor.gold += 30
          mark(16) if turns == 3 && @actor.hp == 52
          break
        end
        @actor.hp -= enemy_atk
      end
      win.dispose
    end
    def scene_transfer(root)
      map2 = load_data(File.join(root, 'Data', 'Map002'))
      return unless map2['width'] == 8 && map2['height'] == 6 &&
        map2['tiles'].is_a?(Table)
      @player_x = 2; @player_y = 2
      @log << 'transferred'
      mark(1024)
    end
    def scene_message_choice
      win = window_with_text(60, 300, 420, 110,
        ['Village elder: welcome, hero.', 'Rest here', 'Keep going'])
      stage = 0; cursor = 0
      loop do
        frame
        if stage == 0
          if Input.trigger?(Input::C)
            stage = 1
            mark(256)
          end
        elsif Input.trigger?(Input::DOWN)
          cursor = [cursor + 1, 1].min
          win.cursor_rect = Rect.new(0, (cursor + 1) * 24, 200, 24)
        elsif Input.trigger?(Input::C)
          @variables[3] = cursor + 1
          @switches[3] = true
          mark(2048) if cursor == 1 && @variables[3] == 2
          break
        end
      end
      win.dispose
    end
    def scene_menu(root)
      win = window_with_text(360, 40, 180, 150,
        ['Items', 'Save', 'End'])
      cursor = 0
      loop do
        frame
        if Input.trigger?(Input::DOWN)
          cursor = [cursor + 1, 2].min
          win.cursor_rect = Rect.new(0, cursor * 24, 140, 24)
        elsif Input.trigger?(Input::C) && cursor == 1
          save_game(root)
          loaded = load_game(root)
          mark(128) if loaded
          break
        elsif Input.trigger?(Input::B)
          break
        end
      end
      win.dispose
    end
    def load_database(root, name)
      %w[rxdata rvdata rvdata2].each do |ext|
        path = File.join(root, 'Data', name + '.' + ext)
        return load_data(path) if File.exist?(path)
      end
      nil
    end
    def scene_data(root)
      actors = load_database(root, 'Actors')
      classes = load_database(root, 'Classes')
      skills = load_database(root, 'Skills')
      items = load_database(root, 'Items')
      enemies = load_database(root, 'Enemies')
      weapons = load_database(root, 'Weapons')
      armors = load_database(root, 'Armors')
      system = load_database(root, 'System')
      return unless actors && classes && skills && items &&
        enemies && weapons && armors && system
      @shop_items = [items[2], weapons[1]]
      @armor = armors[1]
      mark(4096) if actors[1].name == 'Hero' &&
        actors[1].parameters[0, 1] == 50 &&
        classes[1].name == 'Fighter' &&
        classes[1].learnings[0].skill_id == 1 &&
        skills[1].name == 'Spark' && skills[1].sp_cost == 3 &&
        items[1].name == 'Potion' && items[1].price == 50 &&
        enemies[1].name == 'Slime' && enemies[1].maxhp == 30 &&
        system.party_members == [1] &&
        system.start_map_id == 1 && system.words.gold == 'Gold' &&
        items[2].name == 'Herb' && items[2].price == 10 &&
        weapons[1].name == 'Sword' && weapons[1].atk == 5 &&
        armors[1].name == 'Shield' && armors[1].pdef == 3
      before = @actor.hp
      @actor.hp = [@actor.hp + items[1].recover_hp,
        @actor.max_hp].min
      mark(8192) if before == 52 && @actor.hp == 60
      marker = Bitmap.new('Graphics/Pictures/rtp_marker')
      mark(16384) if marker.loaded? && marker.width == 2 &&
        marker.height == 2 &&
        marker.get_pixel(0, 0) == Color.new(0, 255, 0, 255)
      marker.dispose
    end
    def scene_shop
      return unless @shop_items
      lines = @shop_items.map { |i| i.name + ' ' + i.price.to_s }
      win = window_with_text(80, 120, 320, 140, lines + ['Leave'])
      cursor = 0; bought = []
      loop do
        frame
        if Input.trigger?(Input::DOWN)
          cursor = [cursor + 1, 2].min
          win.cursor_rect = Rect.new(0, cursor * 24, 200, 24)
        elsif Input.trigger?(Input::C) && cursor < 2
          item = @shop_items[cursor]
          if @actor.gold >= item.price &&
              !@actor.inventory.key?(item.name)
            @actor.gold -= item.price
            @actor.inventory[item.name] = item
            bought << item.name
            RPG::SE.new('Buy', 90, 100).play
          end
        elsif Input.trigger?(Input::B) || Input.trigger?(Input::C)
          break
        end
      end
      mark(32768) if bought == %w[Herb Sword] &&
        @actor.gold == 5 &&
        @actor.inventory['Herb'].recover_hp == 5
      win.dispose
    end
    def scene_equip
      sword = @actor.inventory['Sword']
      return unless sword
      win = window_with_text(80, 120, 320, 110,
        ['Equip ' + sword.name, 'ATK ' + @actor.effective_atk.to_s])
      loop do
        frame
        if Input.trigger?(Input::C)
          @actor.weapon_name = sword.name
          @actor.weapon_atk = sword.atk
          break
        end
      end
      mark(65536) if @actor.weapon_name == 'Sword' &&
        @actor.effective_atk == 20 && @armor.pdef == 3
      win.dispose
    end
    def scene_status
      lines = [@actor.name + ' Lv' + @actor.level.to_s,
        'HP ' + @actor.hp.to_s + '/' + @actor.max_hp.to_s,
        'ATK ' + @actor.effective_atk.to_s + ' ' +
          @actor.weapon_name.to_s,
        'Gold ' + @actor.gold.to_s]
      win = window_with_text(80, 100, 340, 160, lines)
      loop do
        frame
        break if Input.trigger?(Input::C)
      end
      mark(131072) if lines[0] == 'Hero Lv2' &&
        lines[2] == 'ATK 20 Sword' && lines[3] == 'Gold 5'
      win.dispose
    end

    def scene_audio
      # BGM/BGS are the looping kinds (host player loops them,
      # ME/SE play once); exercise state, last, fade/stop, replay.
      RPG::BGM.new('Field', 80, 100).play(1200)
      RPG::BGS.new('Rain', 60, 90).play
      RPG::ME.new('Fanfare', 70, 100).play
      mark(262144) if Audio.state(:bgm) == ['Field', 80, 100] &&
        Audio.state(:bgs) == ['Rain', 60, 90] &&
        Audio.state(:me) == ['Fanfare', 70, 100] &&
        RPG::BGM.last.name == 'Field' &&
        RPG::BGS.last.name == 'Rain' &&
        RPG::ME.last.name == 'Fanfare'
      RPG::BGS.fade(500)
      RPG::ME.stop
      faded = Audio.state(:bgs).nil? && Audio.state(:me).nil?
      RPG::BGM.new('Town', 75, 105).play
      mark(524288) if faded &&
        Audio.state(:bgm) == ['Town', 75, 105] &&
        RPG::BGM.last.name == 'Town'
      RPG::BGM.stop
    end
    def scene_weather
      # Weather + fog plane + viewport flash + screen fade, the
      # screen-effect surface a map scene drives every frame.
      viewport = Viewport.new(0, 0, Graphics.width, Graphics.height)
      weather = RPG::Weather.new(viewport)
      weather.type = 99
      clamped_type = weather.type == 3
      weather.type = 1
      weather.max = 99
      fog = Plane.new(viewport)
      fog.bitmap = Bitmap.new(64, 64)
      fog.bitmap.fill_rect(0, 0, 64, 64, Color.new(180, 190, 200, 90))
      fog.opacity = 64
      fog.zoom_x = 2.0; fog.zoom_y = 2.0
      fog.blend_type = 1
      viewport.flash(Color.new(255, 255, 255, 128), 10)
      flash_mid = nil
      30.times do |i|
        weather.ox = i; weather.oy = i * 2
        fog.ox = i * 3; fog.oy = i
        weather.update; fog.update; viewport.update
        flash_mid = viewport.flash_rgba if i == 4
        frame
      end
      flash_done = viewport.flash_rgba.nil?
      Graphics.fadeout(10)
      dark = Graphics.brightness == 0
      Graphics.fadein(10)
      mark(2097152) if clamped_type && weather.type == 1 &&
        weather.max == 40 && weather.ox == 29 && weather.oy == 58 &&
        fog.opacity == 64 && fog.zoom_x == 2.0 &&
        fog.blend_type == 1 && fog.ox == 87 && fog.oy == 29 &&
        !flash_mid.nil? && flash_mid[3] > 0 && flash_mid[3] < 128 &&
        flash_done && dark && Graphics.brightness == 255
      fog.dispose; weather.dispose; viewport.dispose
    end
    def scene_event_route
      # Autonomous NPC event: scripted move route (right x3, down
      # x2, left, wait, turn) on an 8x6 grid with passability, plus
      # a conditional branch on switch/variable state.
      npc = Sprite.new
      npc.bitmap = Bitmap.new(32, 32)
      npc.bitmap.fill_rect(0, 0, 32, 32, Color.new(60, 160, 80))
      x = 1; y = 1; direction = 2; steps = 0; waited = 0
      route = [:right, :right, :right, :down, :down, :left,
               :wait, :wait, :turn_up, :up]
      route.each do |cmd|
        frame
        case cmd
        when :wait then waited += 1
        when :turn_up then direction = 8
        else
          dx = cmd == :left ? -1 : cmd == :right ? 1 : 0
          dy = cmd == :up ? -1 : cmd == :down ? 1 : 0
          direction = cmd == :down ? 2 : cmd == :left ? 4 :
            cmd == :right ? 6 : 8
          nx = x + dx; ny = y + dy
          if nx > 0 && ny > 0 && nx < 7 && ny < 5
            x = nx; y = ny; steps += 1
          end
        end
        npc.x = x * 32; npc.y = y * 32; npc.update
      end
      branch = if @switches[1] && @variables[1] >= 15
                 @variables[3] += 10; :rich
               else
                 :poor
               end
      mark(4194304) if x == 3 && y == 2 && steps == 7 &&
        waited == 2 && direction == 8 && branch == :rich &&
        @variables[3] == 12 && npc.x == 96 && npc.y == 64
      npc.dispose
    end
    def scene_picture
      # Show/move/erase picture surface: a sprite interpolated over
      # 60 frames (position, zoom, opacity, angle) with tone, blend
      # and mirror, the way a picture event command drives it.
      pic = Sprite.new
      pic.bitmap = Bitmap.new(64, 48)
      pic.bitmap.fill_rect(0, 0, 64, 48, Color.new(200, 120, 40))
      pic.ox = 32; pic.oy = 24; pic.z = 100
      pic.tone = Tone.new(20, -10, 0, 30)
      pic.blend_type = 1
      pic.mirror = true
      60.times do |i|
        t = (i + 1) / 60.0
        pic.x = (40 + 120 * t).round
        pic.y = (30 + 60 * t).round
        pic.zoom_x = 1.0 + t
        pic.zoom_y = 1.0 + 0.5 * t
        pic.opacity = (255 * t).round
        pic.angle = 90 * t
        pic.update
        frame
      end
      shown = pic.x == 160 && pic.y == 90 && pic.zoom_x == 2.0 &&
        pic.zoom_y == 1.5 && pic.opacity == 255 && pic.angle == 90.0 &&
        pic.tone.red == 20 && pic.tone.gray == 30 &&
        pic.blend_type == 1 && pic.mirror && pic.width == 64 &&
        pic.height == 48
      pic.visible = false
      mark(8388608) if shown && !pic.visible
      pic.dispose
    end
    def scene_animation
      # Battle animation surface: RPG::Animation data (frames and a
      # timing) played on an RPG::Sprite with damage digits and
      # blink, the way a battle scene drives effects per frame.
      anim = RPG::Animation.new
      anim.id = 1; anim.name = 'Spark'
      anim.animation_name = 'Spark'; anim.position = 1
      anim.frame_max = 4
      anim.frames = Array.new(4) do
        f = RPG::Animation::Frame.new
        f.cell_max = 1; f.cell_data = Table.new(1, 8); f
      end
      timing = RPG::Animation::Timing.new
      timing.frame = 2; timing.flash_scope = 1
      timing.flash_duration = 5
      anim.timings = [timing]
      battler = RPG::Sprite.new
      battler.bitmap = Bitmap.new(48, 48)
      battler.bitmap.fill_rect(0, 0, 48, 48, Color.new(80, 160, 200))
      battler.animation(anim, true)
      battler.damage(37, true)
      battler.blink_on
      started = battler.effect? && battler.blink?
      45.times { battler.update; frame }
      battler.animation(nil, false)
      battler.blink_off
      battler.whiten
      16.times { battler.update; frame }
      mark(16777216) if started && !battler.effect? &&
        !battler.blink? && anim.frames.size == 4 &&
        anim.timings[0].frame == 2 && anim.frame_max == 4
      battler.dispose
    end
    def scene_common_event
      # Parallel common event: runs every frame while its switch
      # is on, ticks a counter every 15 active frames, patrols a
      # sprite and redraws a status window; pausing the switch
      # freezes it, the way a parallel-process common event does.
      patrol = Sprite.new
      patrol.bitmap = Bitmap.new(24, 24)
      patrol.bitmap.fill_rect(0, 0, 24, 24, Color.new(160, 80, 200))
      win = window_with_text(16, 16, 220, 72, ['Common event: 0'])
      @switches[3] = true
      active = 0; ticks = 0; paused = 0
      120.times do |i|
        @switches[3] = false if i == 90
        if @switches[3]
          active += 1
          patrol.x = active * 2
          patrol.y = 200 + (active % 20)
          if active % 15 == 0
            ticks += 1
            win.contents = Bitmap.new(188, 40)
            win.contents.draw_text(0, 0, 188, 24,
              'Common event: ' + ticks.to_s)
          end
        else
          paused += 1
        end
        patrol.update
        frame
      end
      mark(67108864) if active == 90 && paused == 30 &&
        ticks == 6 && patrol.x == 180 && patrol.y == 210 &&
        !@switches[3]
      patrol.dispose
      win.dispose
    end
    def scene_balloon_timer
      # Balloon icon + countdown timer HUD, the way a map event
      # shows an emote over a character while a timed objective
      # runs: an 8-pattern balloon sheet cycles above an NPC for
      # 64 frames, and a 3-second timer (frame-rate aware, so XP
      # at 40fps and VX/VX Ace at 60fps both count real seconds)
      # redraws its HUD window each second and expires once.
      npc = Sprite.new
      npc.bitmap = Bitmap.new(32, 48)
      npc.bitmap.fill_rect(0, 0, 32, 48, Color.new(60, 160, 90))
      npc.x = 160; npc.y = 160
      balloon = Sprite.new
      balloon.bitmap = Bitmap.new(256, 32)
      8.times do |i|
        balloon.bitmap.fill_rect(i * 32, 0, 32, 32,
          Color.new(240, 240 - i * 20, 80))
      end
      balloon.x = npc.x; balloon.y = npc.y - 40; balloon.z = 200
      rate = Graphics.frame_rate
      total = 3 * rate
      remaining = total
      shown_seconds = 3
      redraws = 0
      expired = 0
      patterns = []
      win = window_with_text(400, 16, 128, 64, ['0:03'])
      total.times do |i|
        if i < 64
          pattern = (i / 4) % 8
          balloon.src_rect = Rect.new(pattern * 32, 0, 32, 32)
          patterns << pattern if patterns.last != pattern
          balloon.visible = true
        else
          balloon.visible = false
        end
        remaining -= 1
        seconds = (remaining + rate - 1) / rate
        if seconds != shown_seconds
          shown_seconds = seconds
          redraws += 1
          win.contents = Bitmap.new(96, 32)
          win.contents.draw_text(0, 0, 96, 24,
            '0:0' + seconds.to_s)
        end
        expired += 1 if remaining == 0
        balloon.update
        npc.update
        frame
      end
      mark(134217728) if patterns == [0, 1, 2, 3, 4, 5, 6, 7, 0, 1,
          2, 3, 4, 5, 6, 7] && !balloon.visible &&
        balloon.src_rect.x == 224 && balloon.width == 32 &&
        remaining == 0 && shown_seconds == 0 && redraws == 3 &&
        expired == 1 && total == 3 * rate
      balloon.dispose
      npc.dispose
      win.dispose
    end
    def scene_followers_vehicle
      # Party followers + boat vehicle, the way a map scene trails
      # party members behind the leader along the walked path,
      # hides them on boarding, sails the boat over water tiles
      # with a fading wake, then disembarks the party on shore.
      leader = Sprite.new
      leader.bitmap = Bitmap.new(32, 32)
      leader.bitmap.fill_rect(0, 0, 32, 32, Color.new(200, 60, 60))
      followers = Array.new(3) do |i|
        f = Sprite.new
        f.bitmap = Bitmap.new(32, 32)
        f.bitmap.fill_rect(0, 0, 32, 32,
          Color.new(60 + i * 60, 120, 200 - i * 40))
        f
      end
      boat = Sprite.new
      boat.bitmap = Bitmap.new(32, 32)
      boat.bitmap.fill_rect(0, 24, 32, 8, Color.new(140, 90, 40))
      boat.bitmap.fill_rect(14, 4, 4, 20, Color.new(240, 240, 240))
      boat.x = 5 * 32; boat.y = 5 * 32; boat.z = 90
      wake = Sprite.new
      wake.bitmap = Bitmap.new(32, 8)
      wake.bitmap.fill_rect(0, 0, 32, 8, Color.new(180, 220, 255))
      wake.visible = false
      pos = [2, 2]
      trail = [[2, 2], [1, 2], [0, 2]]
      frames = 0
      place = lambda do
        leader.x = pos[0] * 32; leader.y = pos[1] * 32
        followers.each_with_index do |f, i|
          f.x = trail[i][0] * 32; f.y = trail[i][1] * 32
        end
      end
      place.call
      [[1, 0], [1, 0], [0, 1], [1, 0], [0, 1]].each do |step|
        trail = [pos.dup, trail[0], trail[1]]
        pos = [pos[0] + step[0], pos[1] + step[1]]
        8.times do
          place.call
          leader.update
          followers.each { |f| f.update }
          frames += 1
          frame
        end
      end
      walked = pos == [5, 4] &&
        trail == [[5, 3], [4, 3], [4, 2]] &&
        followers[0].x == 160 && followers[2].y == 64
      boarded = 0
      leader.visible = false
      followers.each { |f| f.visible = false }
      boarded += 1 if !leader.visible &&
        followers.none? { |f| f.visible }
      boat_pos = [5, 5]
      sailed = 0
      [[1, 0], [1, 0], [0, 1], [-1, 0]].each do |step|
        wake.x = boat_pos[0] * 32
        wake.y = boat_pos[1] * 32 + 24
        wake.visible = true
        wake.opacity = 200
        boat_pos = [boat_pos[0] + step[0], boat_pos[1] + step[1]]
        sailed += 1
        8.times do
          boat.x = boat_pos[0] * 32; boat.y = boat_pos[1] * 32
          wake.opacity -= 20
          boat.update; wake.update
          frames += 1
          frame
        end
      end
      wake.visible = false
      pos = [6, 4]
      trail = [[6, 3], [6, 2], [6, 1]]
      leader.visible = true
      followers.each { |f| f.visible = true }
      place.call
      mark(536870912) if walked && boarded == 1 && sailed == 4 &&
        boat_pos == [6, 6] && boat.x == 192 && boat.y == 192 &&
        !wake.visible && wake.opacity == 40 && frames == 72 &&
        leader.visible && leader.x == 192 && leader.y == 128 &&
        followers.all? { |f| f.visible } &&
        followers[2].x == 192 && followers[2].y == 32
      leader.dispose
      followers.each { |f| f.dispose }
      boat.dispose
      wake.dispose
    end
    def scene_screen_effects
      # Shake Screen + Change Screen Color Tone + Scroll Map:
      # viewport offset oscillates with decaying amplitude while
      # its tone interpolates to a target and back, then the
      # viewport scrolls two tiles right and one down.
      viewport = Viewport.new(0, 0, Graphics.width, Graphics.height)
      bg = Sprite.new(viewport)
      bg.bitmap = Bitmap.new(64, 64)
      bg.bitmap.fill_rect(0, 0, 64, 64, Color.new(90, 120, 70))
      bg.x = 160; bg.y = 128
      target = Tone.new(-68, 34, 17, 85)
      offsets = []
      tone_mid = nil
      40.times do |i|
        amp = (40 - i) / 4
        offset = (i % 4 < 2) ? amp : -amp
        offsets << offset
        viewport.ox = offset
        bg.x = 160 + offset
        if i < 20
          t = (i + 1) / 20.0
          viewport.tone.set(target.red * t, target.green * t,
            target.blue * t, target.gray * t)
        else
          t = (40 - i) / 20.0
          viewport.tone.set(target.red * t, target.green * t,
            target.blue * t, target.gray * t)
        end
        tone_mid = viewport.tone.dup if i == 19
        viewport.update; bg.update
        frame
      end
      viewport.ox = 0; bg.x = 160
      scroll_x = 0; scroll_y = 0
      32.times do |i|
        scroll_x += 2
        scroll_y += 1 if i < 32
        viewport.ox = scroll_x; viewport.oy = scroll_y
        viewport.update; bg.update
        frame
      end
      mark(33554432) if offsets.first == 10 && offsets[2] == -9 &&
        offsets.max == 10 && offsets.min == -9 &&
        tone_mid == target &&
        viewport.tone.red.abs < 4 && viewport.tone.gray < 5 &&
        viewport.ox == 64 && viewport.oy == 32 &&
        bg.x == 160 && bg.y == 128 && bg.viewport.equal?(viewport)
      bg.dispose; viewport.dispose
    end
    def scene_name_input
      # Name-input window: a character grid cursor moved by
      # Input.repeat? (held RIGHT moves on trigger, then after
      # the repeat delay at the repeat interval), a diagonal
      # DOWN+RIGHT step (Input.dir8 == 3), C to append the
      # highlighted character and B to erase it. Held keys are
      # fed through QuestRuby.input_source for this scene only;
      # the harness source is restored afterwards.
      rows = ['ABCDEFGHIJ', 'KLMNOPQRST', 'UVWXYZabcd']
      win = window_with_text(70, 60, 360, 180,
        ['Enter name'] + rows)
      name = ''
      cx = 0; cy = 0; moves = 0; diagonal = 0; frames = 0
      masks = []
      masks.concat(Array.new(37) { 1 << Input::RIGHT }); masks << 0
      masks << (1 << Input::DOWN) << 0
      masks << (1 << Input::C) << 0
      masks << ((1 << Input::DOWN) | (1 << Input::RIGHT)) << 0
      masks << (1 << Input::C) << 0
      masks << (1 << Input::B) << 0
      masks << (1 << Input::C) << 0
      original = QuestRuby.input_source
      begin
        QuestRuby.input_source = proc { masks.shift || 0 }
        50.times do
          frame
          frames += 1
          diagonal += 1 if Input.dir8 == 3
          if Input.repeat?(Input::RIGHT)
            cx = [cx + 1, 9].min; moves += 1
          end
          if Input.repeat?(Input::LEFT)
            cx = [cx - 1, 0].max; moves += 1
          end
          if Input.repeat?(Input::DOWN)
            cy = [cy + 1, 2].min; moves += 1
          end
          if Input.repeat?(Input::UP)
            cy = [cy - 1, 0].max; moves += 1
          end
          win.cursor_rect = Rect.new(cx * 32, 24 + cy * 24, 32, 24)
          name += rows[cy][cx, 1] if Input.trigger?(Input::C)
          name = name[0...-1] if Input.trigger?(Input::B)
        end
      ensure
        QuestRuby.input_source = original
      end
      mark(268435456) if name == 'NY' && cx == 4 && cy == 2 &&
        moves == 6 && diagonal == 1 && frames == 50 &&
        !Input.press?(Input::RIGHT) && Input.dir8 == 0 &&
        win.cursor_rect.x == 128 && win.cursor_rect.y == 72
      win.dispose
    end
    def scene_transition_window
      # Scene transition + window open/close, the way a map
      # change freezes the old scene, transitions to the new
      # one, and a message window animates its openness over
      # contents painted with gradient and blits.
      win = window_with_text(90, 90, 360, 180, ['Transition'])
      win.openness = 0
      win.open
      opened_at = nil
      10.times do |i|
        win.update
        opened_at = i + 1 if opened_at.nil? && win.open?
        frame
      end
      contents = win.contents
      contents.gradient_fill_rect(0, 0, 32, 8,
        Color.new(255, 0, 0), Color.new(0, 0, 255))
      src = Bitmap.new(4, 4)
      src.fill_rect(0, 0, 4, 4, Color.new(0, 255, 0))
      contents.blt(40, 0, src, Rect.new(0, 0, 4, 4), 128)
      contents.stretch_blt(Rect.new(48, 0, 8, 8), src,
        Rect.new(0, 0, 4, 4))
      text = contents.text_size('Hero')
      painted = contents.get_pixel(0, 0) == Color.new(255, 0, 0, 255) &&
        contents.get_pixel(31, 0) == Color.new(0, 0, 255, 255) &&
        contents.get_pixel(41, 1) == Color.new(0, 128, 0, 128) &&
        contents.get_pixel(55, 7) == Color.new(0, 255, 0, 255) &&
        text.width > 0 && text.height > 0
      src.dispose
      Graphics.freeze
      frozen = QuestRuby.frozen?
      before = Graphics.frame_count
      Graphics.transition(12)
      transitioned = frozen && !QuestRuby.frozen? &&
        Graphics.frame_count - before == 12
      win.close
      closed_at = nil
      10.times do |i|
        win.update
        closed_at = i + 1 if closed_at.nil? && win.close?
        frame
      end
      mark(1073741824) if opened_at == 6 && painted &&
        transitioned && closed_at == 6 && win.openness == 0 &&
        !win.opening? && !win.closing?
      win.dispose
    end
    def scene_wave_bitmap
      # Wave/bush sprite + bitmap effects: a water sprite with
      # wave amplitude/length/speed and bush depth/opacity (the
      # tall-grass/water surface), over bitmaps run through
      # hue_change, blur and radial_blur with exact pixel math.
      water = Sprite.new
      water.bitmap = Bitmap.new(64, 32)
      water.bitmap.fill_rect(0, 0, 64, 32, Color.new(40, 90, 200))
      water.wave_amp = -5
      clamped = water.wave_amp == 0
      water.wave_amp = 8
      water.wave_length = 90
      water.wave_speed = 180
      water.wave_phase = 400
      clamped = clamped && water.wave_phase == 360.0
      water.wave_phase = 0
      water.bush_depth = 12
      water.bush_opacity = 999
      clamped = clamped && water.bush_opacity == 255
      water.bush_opacity = 200
      30.times { water.update; frame }
      waved = clamped && water.wave_amp == 8 &&
        water.wave_length == 90 && water.wave_speed == 180 &&
        water.wave_phase == 90.0 && water.bush_depth == 12 &&
        water.bush_opacity == 200
      hue = Bitmap.new(2, 2)
      hue.fill_rect(0, 0, 2, 2, Color.new(255, 0, 0))
      hue.hue_change(120)
      green = hue.get_pixel(0, 0) == Color.new(0, 255, 0, 255)
      hue.hue_change(120)
      blue = hue.get_pixel(1, 1) == Color.new(0, 0, 255, 255)
      soft = Bitmap.new(3, 3)
      soft.fill_rect(0, 0, 3, 3, Color.new(0, 0, 0))
      soft.set_pixel(1, 1, Color.new(255, 255, 255))
      soft.blur
      blurred = soft.get_pixel(1, 1) == Color.new(28, 28, 28, 255) &&
        soft.get_pixel(0, 0) == Color.new(64, 64, 64, 255) &&
        soft.get_pixel(1, 0) == Color.new(43, 43, 43, 255)
      radial = Bitmap.new(5, 5)
      radial.fill_rect(0, 0, 5, 5, Color.new(10, 20, 30))
      radial.radial_blur(30, 4)
      spun = radial.get_pixel(2, 2) == Color.new(10, 20, 30, 255) &&
        radial.get_pixel(0, 0) == Color.new(10, 20, 30, 255)
      mark(4294967296) if waved && green && blue && blurred && spun
      water.dispose; hue.dispose; soft.dispose; radial.dispose
    end
    def scene_cache
      # RPG::Cache: the bitmap cache every default script
      # loads through. Same kind/name/hue returns the identical
      # Bitmap, a different hue or load_bitmap folder key is a
      # separate entry, an empty name yields the shared 32x32
      # empty bitmap, and clear disposes entries so the next
      # fetch reloads from the RTP root.
      RPG::Cache.clear
      first = RPG::Cache.picture('Graphics/Pictures/rtp_marker')
      again = RPG::Cache.picture('Graphics/Pictures/rtp_marker')
      hued = RPG::Cache.picture('Graphics/Pictures/rtp_marker', 120)
      loaded = RPG::Cache.load_bitmap('Graphics/Pictures/',
        'rtp_marker')
      empty = RPG::Cache.picture('')
      sprite = Sprite.new
      sprite.bitmap = first
      sprite.x = 64; sprite.y = 64
      30.times { sprite.update; frame }
      cached = first.equal?(again) && !first.equal?(hued) &&
        !first.equal?(loaded) && first.loaded? &&
        first.width == 2 && first.height == 2 &&
        first.get_pixel(0, 0) == Color.new(0, 255, 0, 255) &&
        hued.loaded? && loaded.loaded? &&
        empty.equal?(RPG::Cache.empty_bitmap) &&
        empty.width == 32 && empty.height == 32 &&
        sprite.bitmap.equal?(first) && !first.disposed?
      sprite.dispose
      RPG::Cache.clear
      refetched = RPG::Cache.picture('Graphics/Pictures/rtp_marker')
      mark(8589934592) if cached && first.disposed? &&
        hued.disposed? && loaded.disposed? && empty.disposed? &&
        !refetched.equal?(first) && refetched.loaded? &&
        !refetched.disposed? &&
        refetched.get_pixel(1, 1) == Color.new(0, 255, 0, 255)
    end
    def scene_database(root)
      # Database round-trip: the RPG::* data classes a real
      # game loads from Data/*.rxdata (Map with event pages,
      # Tileset, Troop, State, MapInfo, CommonEvent) survive
      # save_data/load_data with nested Tables and command
      # lists intact, and dup copies are independent.
      map = RPG::Map.new(10, 8)
      map.tileset_id = 3
      map.autoplay_bgm = true
      map.bgm = RPG::BGM.new('Field', 80, 100)
      map.encounter_list = [1, 2]
      map.encounter_step = 25
      map.data[1, 2, 0] = 101
      map.data[9, 7, 2] = 384
      event = RPG::Event.new(4, 5)
      event.id = 7; event.name = 'Chest'
      page = event.pages[0]
      page.condition.switch1_valid = true
      page.condition.switch1_id = 1
      page.condition.self_switch_ch = 'B'
      page.graphic.character_name = 'Chest01'
      page.graphic.direction = 8
      page.move_type = 3; page.move_speed = 4
      page.move_route.list = [RPG::MoveCommand.new(1),
        RPG::MoveCommand.new(0)]
      page.trigger = 1
      page.list = [RPG::EventCommand.new(101, 0, ['Gold!']),
        RPG::EventCommand.new(0, 0, [])]
      map.events = { 7 => event }
      tileset = RPG::Tileset.new
      tileset.id = 3; tileset.name = 'Field'
      tileset.autotile_names[0] = 'Water'
      tileset.passages[5] = 15
      tileset.priorities[5] = 2
      tileset.terrain_tags[5] = 1
      troop = RPG::Troop.new
      troop.id = 1; troop.name = 'Slimes'
      member = RPG::Troop::Member.new
      member.enemy_id = 1; member.x = 320; member.y = 240
      troop.members = [member]
      troop.pages[0].condition.turn_valid = true
      troop.pages[0].condition.turn_b = 2
      state = RPG::State.new
      state.id = 2; state.name = 'Poison'
      state.slip_damage = true; state.rating = 7
      state.plus_state_set = [3]
      info = RPG::MapInfo.new
      info.name = 'Field'; info.order = 1; info.expanded = true
      common = RPG::CommonEvent.new
      common.id = 1; common.name = 'Heal'; common.trigger = 1
      common.list = [RPG::EventCommand.new(314, 0, [0, 1]),
        RPG::EventCommand.new(0, 0, [])]
      bundle = { 'map' => map, 'tileset' => tileset,
        'troop' => troop, 'state' => state,
        'infos' => { 1 => info }, 'common' => [nil, common] }
      path = File.join(root, 'Data', 'DatabaseRoundTrip')
      save_data(bundle, path)
      loaded = load_data(path)
      File.delete(path)
      lm = loaded['map']
      le = lm.events[7]
      lp = le.pages[0]
      round_trip = lm.tileset_id == 3 && lm.width == 10 &&
        lm.height == 8 && lm.autoplay_bgm &&
        lm.bgm.name == 'Field' && lm.bgm.volume == 80 &&
        lm.encounter_list == [1, 2] && lm.encounter_step == 25 &&
        lm.data[1, 2, 0] == 101 && lm.data[9, 7, 2] == 384 &&
        le.name == 'Chest' && le.x == 4 && le.y == 5 &&
        lp.condition.switch1_valid &&
        lp.condition.self_switch_ch == 'B' &&
        lp.graphic.character_name == 'Chest01' &&
        lp.graphic.direction == 8 && lp.move_speed == 4 &&
        lp.move_route.list.map { |c| c.code } == [1, 0] &&
        lp.trigger == 1 &&
        lp.list[0].code == 101 &&
        lp.list[0].parameters == ['Gold!'] &&
        loaded['tileset'].autotile_names[0] == 'Water' &&
        loaded['tileset'].passages[5] == 15 &&
        loaded['tileset'].priorities[5] == 2 &&
        loaded['tileset'].terrain_tags[5] == 1 &&
        loaded['troop'].members[0].x == 320 &&
        loaded['troop'].pages[0].condition.turn_b == 2 &&
        loaded['state'].slip_damage &&
        loaded['state'].plus_state_set == [3] &&
        loaded['infos'][1].expanded &&
        loaded['common'][1].list[0].parameters == [0, 1]
      copy = map.dup
      copy.data[1, 2, 0] = 999
      copy.events[7].name = 'Changed'
      copy.events[7].pages[0].list[0].parameters = ['No']
      independent = map.data[1, 2, 0] == 101 &&
        map.events[7].name == 'Chest' &&
        map.events[7].pages[0].list[0].parameters == ['Gold!']
      30.times { frame }
      mark(2147483648) if round_trip && independent
    end
    def scene_parallax
      # Parallax plane + viewport: the scrolling background
      # surface map scenes drive with ox/oy every frame.
      # Rect copies clamp negative sizes, opacity/blend clamp,
      # flash fades linearly, dup colour/tone are independent,
      # and dispose unregisters without disposing the bitmap.
      planes_before = Plane.registry.size
      viewports_before = Viewport.registry.size
      src = Rect.new(16, 24, -5, 200)
      viewport = Viewport.new(src)
      src.x = 99
      rect_copied = viewport.rect == Rect.new(16, 24, 0, 200)
      viewport.rect = Rect.new(0, 0, 320, 240)
      viewport.z = 3; viewport.ox = 4; viewport.oy = -2
      viewport.tone = Tone.new(-10, 20, 30, 40)
      plane = Plane.new(viewport)
      defaults = plane.visible && plane.opacity == 255 &&
        plane.blend_type == 0 && plane.zoom_x == 1.0 &&
        plane.zoom_y == 1.0 && plane.color.alpha == 0 &&
        plane.tone.gray == 0 && plane.viewport.equal?(viewport) &&
        viewport.scene_order < plane.scene_order &&
        Plane.registry.size == planes_before + 1 &&
        Viewport.registry.size == viewports_before + 1
      plane.bitmap = Bitmap.new(64, 48)
      plane.bitmap.fill_rect(0, 0, 64, 48, Color.new(30, 60, 90))
      plane.opacity = 999
      clamped = plane.opacity == 255
      plane.opacity = -5
      clamped = clamped && plane.opacity == 0
      plane.opacity = 180
      plane.blend_type = 9
      clamped = clamped && plane.blend_type == 2
      plane.blend_type = -1
      clamped = clamped && plane.blend_type == 0
      plane.blend_type = 1
      plane.z = 5; plane.zoom_x = 1.5; plane.zoom_y = 0.5
      plane.visible = false
      hidden = !plane.visible
      plane.visible = true
      plane.color = Color.new(10, 20, 30, 40)
      plane.tone = Tone.new(-10, 20, 30, 40)
      copy = plane.dup
      copy.color.red = 99; copy.tone.gray = 99
      independent = plane.color.red == 10 &&
        plane.tone.gray == 40 &&
        Plane.registry.size == planes_before + 1
      60.times do
        plane.ox = (plane.ox + 2) % 64
        plane.oy = (plane.oy - 1) % 48
        plane.update; viewport.update; frame
      end
      scrolled = plane.ox == 56 && plane.oy == 36
      plane.flash(Color.new(255, 0, 0, 100), 10)
      5.times { plane.update; frame }
      flash_mid = plane.flash_rgba == [255, 0, 0, 50]
      5.times { plane.update; frame }
      flash_done = plane.flash_rgba.nil?
      bitmap = plane.bitmap
      plane.dispose; viewport.dispose
      mark(17179869184) if rect_copied && defaults && clamped &&
        hidden && independent && scrolled && flash_mid &&
        flash_done && plane.opacity == 180 &&
        plane.blend_type == 1 && plane.z == 5 &&
        plane.zoom_x == 1.5 && plane.zoom_y == 0.5 &&
        viewport.rect == Rect.new(0, 0, 320, 240) &&
        viewport.z == 3 && viewport.ox == 4 &&
        viewport.oy == -2 &&
        viewport.tone == Tone.new(-10, 20, 30, 40) &&
        plane.disposed? && viewport.disposed? &&
        !bitmap.disposed? &&
        Plane.registry.size == planes_before &&
        Viewport.registry.size == viewports_before
      bitmap.dispose
    end
    def scene_font_table
      # Font defaults + Table resize: Main scripts set Font
      # defaults once and every window inherits them; map
      # editors resize Table data keeping the overlap.
      saved = [Font.default_name, Font.default_size,
        Font.default_bold, Font.default_italic,
        Font.default_color, Font.default_out_color,
        Font.default_outline, Font.default_shadow]
      Font.default_name = ['Quest Sans', 'Quest Serif']
      Font.default_size = 28
      Font.default_bold = true
      Font.default_color = Color.new(10, 20, 30, 40)
      Font.default_out_color = Color.new(50, 60, 70, 80)
      Font.default_outline = false
      Font.default_shadow = true
      font = Font.new
      inherited = font.name == ['Quest Sans', 'Quest Serif'] &&
        font.size == 28 && font.bold && !font.italic &&
        font.color == Color.new(10, 20, 30, 40) &&
        font.out_color == Color.new(50, 60, 70, 80) &&
        !font.outline && font.shadow &&
        Font.exist?('Quest Serif') && !Font.exist?('Nope')
      font.color.red = 99
      independent = Font.default_color.red == 10
      Font.default_size = 0
      clamped = Font.default_size == 1
      Font.default_size = 5000
      clamped = clamped && Font.default_size == 1000
      explicit = Font.new('Mono', 12)
      explicit_ok = explicit.name == 'Mono' &&
        explicit.size == 12 && explicit.bold
      copy = font.dup
      copy.name[0] << 'X'; copy.color.red = 1
      dup_ok = font.name[0] == 'Quest Sans' &&
        font.color.red == 99
      table = Table.new(3, 2, 2)
      table[2, 1, 1] = 32767; table[0, 0, 0] = -32768
      table[1, 0, 0] = 40000
      saturated = table[1, 0, 0] == 32767 &&
        table[9, 9, 9].nil?
      table.resize(4, 3, 1)
      grown = table.xsize == 4 && table.ysize == 3 &&
        table.zsize == 1 && table[0, 0, 0] == -32768 &&
        table[3, 2, 0] == 0 && table[2, 1, 1].nil?
      table.resize(2, 1)
      shrunk = table.xsize == 2 && table[0, 0] == -32768 &&
        table[1, 0] == 32767
      loaded = Marshal.load(Marshal.dump(table))
      round_trip = loaded.xsize == 2 && loaded.ysize == 1 &&
        loaded[1, 0] == 32767
      Font.default_name, Font.default_size, Font.default_bold,
        Font.default_italic, Font.default_color,
        Font.default_out_color, Font.default_outline,
        Font.default_shadow = saved
      restored = Font.default_size == saved[1] &&
        Font.default_name == saved[0]
      30.times { frame }
      mark(34359738368) if inherited && independent &&
        clamped && explicit_ok && dup_ok && saturated &&
        grown && shrunk && round_trip && restored
    end
    def scene_tilemap_scroll
      # Tilemap scroll: map scenes assign tileset/autotiles/
      # map_data/priorities once, then scroll ox/oy per frame
      # inside a viewport and dispose on transfer.
      viewport = Viewport.new(0, 0, 320, 240)
      tilemap = Tilemap.new(viewport)
      defaults = tilemap.viewport.equal?(viewport) &&
        tilemap.visible && tilemap.ox == 0 && tilemap.oy == 0 &&
        tilemap.tileset.nil? && tilemap.map_data.nil? &&
        tilemap.autotiles.size == 7 &&
        tilemap.autotiles.all? { |a| a.nil? } &&
        tilemap.bitmaps.size == 9 &&
        Tilemap.registry.include?(tilemap)
      tilemap.tileset = Bitmap.new(256, 256)
      tilemap.tileset.fill_rect(0, 0, 32, 32, Color.new(90, 160, 90))
      tilemap.autotiles[0] = Bitmap.new(96, 128)
      tilemap.autotiles[1] = Bitmap.new(96, 128)
      data = Table.new(10, 8, 3)
      data[0, 0, 0] = 384; data[1, 0, 1] = 400; data[9, 7, 2] = 511
      tilemap.map_data = data
      tilemap.priorities = Table.new(1024)
      tilemap.priorities[384] = 0; tilemap.priorities[400] = 5
      tilemap.flags = Table.new(1024)
      tilemap.flags[400] = 1
      tilemap.flash_data = Table.new(10, 8)
      tilemap.flash_data[2, 3] = 7
      assigned = tilemap.map_data[9, 7, 2] == 511 &&
        tilemap.priorities[400] == 5 && tilemap.flags[400] == 1 &&
        tilemap.flash_data[2, 3] == 7 &&
        tilemap.autotiles[0].width == 96 &&
        tilemap.tileset.get_pixel(0, 0) == Color.new(90, 160, 90)
      masks = Tilemap.floor_shape_mask(0) == 255 &&
        Tilemap.floor_shape_mask(15) == 85 &&
        Tilemap.floor_shape_mask(32) == 17 &&
        Tilemap.floor_shape_mask(47) == 0
      other = Tilemap.new
      30.times do
        tilemap.ox += 2; tilemap.oy += 1
        tilemap.update
        frame
      end
      scrolled = tilemap.ox == 60 && tilemap.oy == 30 &&
        other.ox == 0 && other.oy == 0
      tilemap.visible = false
      hidden = !tilemap.visible && other.visible
      other.dispose
      tilemap.dispose
      viewport.dispose
      disposed = tilemap.disposed? && other.disposed? &&
        !Tilemap.registry.include?(tilemap) &&
        !Tilemap.registry.include?(other)
      mark(68719476736) if defaults && assigned && masks &&
        scrolled && hidden && disposed
    end
    def scene_value_objects
      # Color/Tone/Rect value objects: scripts copy them with
      # set(other), tweak channels with clamping, and Marshal
      # them inside save/database files.
      color = Color.new(300, -5, 128.5, 999)
      clamped = color.red == 255 && color.green == 0 &&
        color.blue == 128.5 && color.alpha == 255
      copy = Color.new(1, 2, 3, 4)
      copy.set(color)
      copied = copy == color && !copy.equal?(color)
      copy.red = 10
      independent = color.red == 255 && copy.red == 10
      loaded = Marshal.load(Marshal.dump(color))
      color_dump = color._dump.bytesize == 32 && loaded == color &&
        !loaded.equal?(color)
      tone = Tone.new(-300, 40, 300, 999)
      tone_clamped = tone.red == -255 && tone.green == 40 &&
        tone.blue == 255 && tone.gray == 255
      tone_copy = Tone.new(0, 0, 0)
      tone_copy.set(tone)
      tone_loaded = Marshal.load(Marshal.dump(tone))
      tone_ok = tone_copy == tone && tone_loaded == tone &&
        tone._dump.bytesize == 32 && Tone.new(1, 2, 3).gray == 0
      rect = Rect.new(4, 8, 32, 24)
      rect_copy = Rect.new
      rect_copy.set(rect)
      rect_copy.x = 9
      rect_ok = rect_copy == Rect.new(9, 8, 32, 24) &&
        rect.x == 4 && !rect.empty? && Rect.new.empty? &&
        Rect.new(0, 0, 0, 10).empty? &&
        Marshal.load(Marshal.dump(rect)) == rect
      dup_color = color.dup
      dup_color.blue = 1
      dup_ok = color.blue == 128.5 && dup_color.blue == 1
      30.times { frame }
      mark(137438953472) if clamped && copied && independent &&
        color_dump && tone_clamped && tone_ok && rect_ok && dup_ok
    end
    def scene_sprite_transform
      # Sprite transform: character/picture scripts crop src_rect
      # per animation frame, zoom/mirror/rotate, flash on hit, and
      # dup sprites for shadows; clamps keep bad values sane.
      viewport = Viewport.new(0, 0, 320, 240)
      sprite = Sprite.new(viewport)
      bitmap = Bitmap.new(96, 128)
      bitmap.fill_rect(0, 0, 96, 128, Color.new(30, 120, 200))
      sprite.bitmap = bitmap
      full = sprite.src_rect == Rect.new(0, 0, 96, 128) &&
        sprite.width == 96 && sprite.height == 128 &&
        sprite.viewport.equal?(viewport) && sprite.visible &&
        sprite.opacity == 255 && sprite.blend_type == 0 &&
        sprite.bush_depth == 0 && sprite.bush_opacity == 128 &&
        sprite.zoom_x == 1.0 && sprite.zoom_y == 1.0 &&
        sprite.angle == 0 && !sprite.mirror &&
        Sprite.registry.include?(sprite)
      sprite.src_rect = Rect.new(32, 64, 32, 32)
      sprite.x = 100; sprite.y = 80; sprite.z = 5
      sprite.ox = 16; sprite.oy = 32
      sprite.zoom_x = 2.0; sprite.zoom_y = 0.5
      sprite.angle = 45; sprite.mirror = true
      sprite.color = Color.new(10, 20, 30, 40)
      sprite.tone = Tone.new(-10, 20, 30, 40)
      cropped = sprite.width == 32 && sprite.height == 32 &&
        sprite.src_rect.x == 32 && sprite.src_rect.y == 64
      sprite.opacity = 999; sprite.blend_type = 9
      sprite.bush_depth = -4; sprite.bush_opacity = -1
      clamped = sprite.opacity == 255 && sprite.blend_type == 2 &&
        sprite.bush_depth == 0 && sprite.bush_opacity == 0
      sprite.opacity = -5; sprite.blend_type = -1
      clamped = clamped && sprite.opacity == 0 &&
        sprite.blend_type == 0
      sprite.opacity = 200; sprite.blend_type = 1
      sprite.bush_depth = 12; sprite.bush_opacity = 90
      sprite.flash(Color.new(255, 0, 0, 200), 10)
      flash_start = sprite.flash_rgba == [255, 0, 0, 200]
      5.times { sprite.update; frame }
      flash_mid = sprite.flash_rgba == [255, 0, 0, 100]
      copy = sprite.dup
      copy.src_rect.x = 0; copy.color.red = 99
      copy.tone.red = 99; copy.x = 1
      dup_ok = sprite.src_rect.x == 32 && sprite.color.red == 10 &&
        sprite.tone.red == -10 && sprite.x == 100 &&
        copy.bitmap.equal?(bitmap) &&
        copy.flash_rgba == [255, 0, 0, 100]
      5.times { sprite.update; frame }
      flash_done = sprite.flash_rgba.nil?
      sprite.flash(Color.new(0, 255, 0, 255), 0)
      flash_done = flash_done && sprite.flash_rgba.nil?
      copy.dispose
      sprite.bitmap = nil
      cleared = sprite.bitmap.nil? &&
        sprite.src_rect == Rect.new(0, 0, 0, 0) &&
        sprite.width == 0 && !bitmap.disposed?
      sprite.dispose
      viewport.dispose
      disposed = sprite.disposed? && copy.disposed? &&
        !Sprite.registry.include?(sprite) &&
        !Sprite.registry.include?(copy)
      bitmap.dispose
      mark(274877906944) if full && cropped && clamped &&
        flash_start && flash_mid && dup_ok && flash_done &&
        cleared && disposed
    end
    def scene_window_metrics
      # Window metrics: menu/message scripts size contents from
      # padding, fade opacity layers, move/resize windows, and
      # read text colours from the 128x128 windowskin palette.
      win = Window.new(10, 20, 200, 120)
      defaults = win.x == 10 && win.y == 20 && win.width == 200 &&
        win.height == 120 && win.padding == 12 &&
        win.padding_bottom == 12 && win.contents_width == 176 &&
        win.contents_height == 96 && win.opacity == 255 &&
        win.back_opacity == 255 && win.contents_opacity == 255 &&
        win.openness == 255 && win.open? && !win.close? &&
        win.active && win.visible && win.arrows_visible &&
        !win.pause && win.cursor_rect == Rect.new(0, 0, 0, 0) &&
        win.windowskin.nil? && win.contents.nil? &&
        Window.registry.include?(win)
      win.padding = 16; win.padding_bottom = 20
      padded = win.contents_width == 168 &&
        win.contents_height == 84
      win.padding = -5; win.padding_bottom = -1
      padded = padded && win.padding == 0 &&
        win.padding_bottom == 0 && win.contents_width == 200 &&
        win.contents_height == 120
      win.padding = 12; win.padding_bottom = 12
      win.opacity = 999; win.back_opacity = -3
      win.contents_opacity = 300; win.openness = -1
      clamped = win.opacity == 255 && win.back_opacity == 0 &&
        win.contents_opacity == 255 && win.openness == 0 &&
        win.close? && !win.open?
      win.opacity = 180; win.back_opacity = 200
      win.contents_opacity = 150; win.openness = 255
      clamped = clamped && win.opacity == 180 &&
        win.back_opacity == 200 && win.contents_opacity == 150 &&
        win.open?
      moved = win.move(30, 40, 160, 96).equal?(win) &&
        win.x == 30 && win.y == 40 && win.width == 160 &&
        win.height == 96 && win.contents_width == 136 &&
        win.contents_height == 72
      win.width = -10; win.height = -10
      moved = moved && win.width == 0 && win.height == 0 &&
        win.contents_width == 0 && win.contents_height == 0
      win.move(30, 40, 160, 96)
      win.padding = 100; win.padding_bottom = 100
      moved = moved && win.contents_width == 0 &&
        win.contents_height == 0
      win.padding = 12; win.padding_bottom = 12
      win.cursor_rect = Rect.new(4, 8, -10, 24)
      cursor = win.cursor_rect.x == 4 && win.cursor_rect.y == 8 &&
        win.cursor_rect.width == 0 && win.cursor_rect.height == 24
      win.cursor_rect = Rect.new(0, 0, 120, 24)
      cursor = cursor && win.cursor_rect.width == 120
      white = win.text_color(0)
      no_skin = white.red == 255 && white.green == 255 &&
        white.blue == 255 && white.alpha == 255 &&
        win.frame_bitmap.nil?
      small = Bitmap.new(64, 64)
      win.windowskin = small
      wrong_size = win.text_color(1).red == 255 &&
        win.frame_bitmap.nil?
      small.dispose
      skin = Bitmap.new(128, 128)
      skin.fill_rect(64, 96, 8, 8, Color.new(10, 20, 30))
      skin.fill_rect(72, 96, 8, 8, Color.new(40, 50, 60))
      skin.fill_rect(120, 120, 8, 8, Color.new(70, 80, 90))
      win.windowskin = skin
      c0 = win.text_color(0); c1 = win.text_color(1)
      c31 = win.text_color(31)
      palette = c0.red == 10 && c0.green == 20 && c0.blue == 30 &&
        c1.red == 40 && c1.green == 50 && c1.blue == 60 &&
        c31.red == 70 && c31.green == 80 && c31.blue == 90 &&
        win.text_color(99).red == 70 &&
        win.text_color(-3).red == 10
      frame = win.frame_bitmap
      framed = !frame.nil? && frame.width == 160 &&
        frame.height == 96 && win.frame_bitmap.equal?(frame)
      contents = Bitmap.new(win.contents_width, win.contents_height)
      contents.draw_text(0, 0, 136, 24, 'Metrics')
      win.contents = contents
      framed = framed && win.contents.equal?(contents)
      10.times { frame }
      skin.dispose
      after_dispose = win.text_color(0).red == 255 &&
        win.frame_bitmap.nil?
      win.dispose
      disposed = win.disposed? &&
        !Window.registry.include?(win) && !contents.disposed?
      contents.dispose
      mark(549755813888) if defaults && padded && clamped &&
        moved && cursor && no_skin && wrong_size && palette &&
        framed && after_dispose && disposed
    end
    def scene_audio_direct
      # Direct Audio module surface (not via RPG::BGM etc.):
      # volume/pitch clamps, start-position floor, fade/stop
      # clearing state and position, setup_midi no-op, plus a
      # screen-size Graphics.snap_to_bitmap.
      Audio.drain_commands
      Audio.bgm_play('DirectBgm', 250, 10, -50)
      Audio.bgs_play('DirectBgs', -5, 999, 700)
      Audio.me_play('DirectMe')
      Audio.se_play('DirectSe', 55, 130)
      playing = Audio.state(:bgm) == ['DirectBgm', 100, 50] &&
        Audio.state(:bgs) == ['DirectBgs', 0, 150] &&
        Audio.state(:me) == ['DirectMe', 100, 100] &&
        Audio.state(:se) == ['DirectSe', 55, 130] &&
        Audio.bgm_pos == 0 && Audio.bgs_pos == 700
      Audio.bgm_fade(-100)
      Audio.bgs_stop
      Audio.me_fade(250)
      Audio.se_stop
      stopped = Audio.state(:bgm).nil? && Audio.state(:bgs).nil? &&
        Audio.state(:me).nil? && Audio.state(:se).nil? &&
        Audio.bgm_pos == 0 && Audio.bgs_pos == 0
      Audio.setup_midi
      Audio.drain_commands
      snap = Graphics.snap_to_bitmap
      snapped = snap.is_a?(Bitmap) &&
        snap.width == Graphics.width &&
        snap.height == Graphics.height && !snap.disposed?
      snap.dispose
      mark(1099511627776) if playing && stopped && snapped &&
        snap.disposed?
    end
    def scene_soak
      # 1800 frames (30s at 60fps simulated) with moving sprites,
      # per-frame scene publishing, periodic Bitmap churn and
      # GC.start; registries must not leak disposed sprites.
      registry_before = Sprite.registry.size
      sprites = []
      8.times do |j|
        s = Sprite.new
        s.bitmap = Bitmap.new(32, 32)
        s.bitmap.fill_rect(0, 0, 32, 32, Color.new(40 + j * 20, 80, 160))
        sprites << s
      end
      start_count = Graphics.frame_count
      gc_before = GC.count
      churn = 0
      1800.times do |i|
        sprites.each_with_index do |s, j|
          s.x = (i * (j + 1)) % 400
          s.y = (i + j * 16) % 300
          s.opacity = 128 + ((i + j) % 128)
          s.update
        end
        if i % 60 == 59
          tmp = Bitmap.new(64, 64)
          tmp.fill_rect(0, 0, 64, 64, Color.new(i % 256, 64, 64))
          tmp.dispose
          churn += 1
          GC.start
        end
        frame
      end
      sprites.each { |s| s.dispose }
      mark(1048576) if Graphics.frame_count - start_count == 1800 &&
        churn == 30 && GC.count > gc_before &&
        sprites.all? { |s| s.disposed? } &&
        Sprite.registry.size == registry_before
    end
    def save_game(root)
      data = { 'actor' => @actor.to_h, 'x' => @player_x,
        'y' => @player_y, 'chest' => @chest_open,
        'enemy' => @enemy_defeated }
      save_data(data, File.join(root, 'Save01'))
    end
    def load_game(root)
      data = load_data(File.join(root, 'Save01'))
      restored = Actor.from_h(data['actor'])
      ok = restored.gold == @actor.gold &&
        restored.level == @actor.level &&
        data['x'] == @player_x && data['y'] == @player_y &&
        data['chest'] == true && data['enemy'] == true
      @actor = restored
      ok
    end
  end
end

SampleGame.run(QuestRuby.game_root)
