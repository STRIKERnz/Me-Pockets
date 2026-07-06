package com.mepockets;

import com.google.inject.Provides;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import javax.inject.Inject;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.UnsupportedAudioFileException;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.events.NpcChanged;
import net.runelite.api.events.NpcDespawned;
import net.runelite.api.events.NpcSpawned;
import net.runelite.api.events.OverheadTextChanged;
import net.runelite.api.gameval.NpcID;
import net.runelite.client.RuneLite;
import net.runelite.client.audio.AudioPlayer;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.util.Text;

@Slf4j
@PluginDescriptor(
	name = "Me Pockets",
	description = "Plays a custom sound when a Master Farmer catches you pickpocketing",
	tags = {"master", "farmer", "pickpocket", "thieving", "sound"}
)
public class MePocketsPlugin extends Plugin
{
	private static final int CATCH_WINDOW_TICKS = 2;
	private static final String CATCH_MESSAGE = "cor blimey mate what are ye doing in me pockets";
	private static final String FALLBACK_SOUND = "/com/mepockets/master-farmer.wav";
	private static final File SOUND_DIR = new File(RuneLite.RUNELITE_DIR, "me-pockets");
	private static final File CUSTOM_SOUND = new File(SOUND_DIR, "master-farmer.wav");
	private static final File BUNDLED_SOUND = new File(SOUND_DIR, "bundled-master-farmer.wav");
	private final Set<NPC> masterFarmers = new HashSet<>();
	private final Map<NPC, String> lastOverheadText = new HashMap<>();
	private int lastCatchTextTick = Integer.MIN_VALUE;
	private int lastLocalHitsplatTick = Integer.MIN_VALUE;
	private int lastPlayedTick = Integer.MIN_VALUE;

	@Inject
	private Client client;

	@Inject
	private MePocketsConfig config;

	@Inject
	private AudioPlayer audioPlayer;

	@Inject
	private ScheduledExecutorService executorService;

	@Override
	protected void startUp()
	{
		executorService.execute(this::cacheBundledSound);
		log.debug("Me Pockets started");
	}

	@Override
	protected void shutDown()
	{
		masterFarmers.clear();
		lastOverheadText.clear();
		lastCatchTextTick = Integer.MIN_VALUE;
		lastLocalHitsplatTick = Integer.MIN_VALUE;
		lastPlayedTick = Integer.MIN_VALUE;
		log.debug("Me Pockets stopped");
	}

	@Subscribe
	public void onNpcSpawned(NpcSpawned event)
	{
		NPC npc = event.getNpc();
		if (isMasterFarmer(npc))
		{
			masterFarmers.add(npc);
		}
	}

	@Subscribe
	public void onNpcDespawned(NpcDespawned event)
	{
		NPC npc = event.getNpc();
		masterFarmers.remove(npc);
		lastOverheadText.remove(npc);
	}

	@Subscribe
	public void onNpcChanged(NpcChanged event)
	{
		NPC npc = event.getNpc();
		if (isMasterFarmer(npc))
		{
			masterFarmers.add(npc);
		}
		else
		{
			masterFarmers.remove(npc);
			lastOverheadText.remove(npc);
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		if (!config.enabled())
		{
			return;
		}

		for (NPC npc : masterFarmers)
		{
			checkCatchText(npc, npc.getOverheadText());
		}
	}

	@Subscribe
	public void onOverheadTextChanged(OverheadTextChanged event)
	{
		if (!config.enabled())
		{
			return;
		}

		Actor actor = event.getActor();
		if (!(actor instanceof NPC) || !isMasterFarmer((NPC) actor))
		{
			return;
		}

		checkCatchText((NPC) actor, event.getOverheadText());
	}

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied event)
	{
		if (!config.enabled() || event.getActor() != client.getLocalPlayer() || !event.getHitsplat().isMine())
		{
			return;
		}

		lastLocalHitsplatTick = client.getTickCount();
		log.debug("Local player hitsplat detected on tick {}", lastLocalHitsplatTick);
		playIfLocalPlayerWasCaught();
	}

	private void checkCatchText(NPC npc, String overheadText)
	{
		String previousText = lastOverheadText.put(npc, overheadText);
		if (overheadText == null || overheadText.equals(previousText))
		{
			return;
		}

		String message = normalizeMessage(overheadText);
		log.debug("Master Farmer overhead text: {}", message);
		if (message.contains(CATCH_MESSAGE))
		{
			lastCatchTextTick = client.getTickCount();
			log.debug("Master Farmer catch text matched on tick {}", lastCatchTextTick);
			playIfLocalPlayerWasCaught();
		}
	}

	private void playIfLocalPlayerWasCaught()
	{
		int tick = client.getTickCount();
		if (lastPlayedTick != Integer.MIN_VALUE && tick - lastPlayedTick <= CATCH_WINDOW_TICKS)
		{
			return;
		}

		if (Math.abs(lastCatchTextTick - lastLocalHitsplatTick) > CATCH_WINDOW_TICKS)
		{
			log.debug(
				"Ignoring Master Farmer catch sound; catch tick={}, local hitsplat tick={}",
				lastCatchTextTick,
				lastLocalHitsplatTick
			);
			return;
		}

		lastPlayedTick = tick;
		log.debug("Local player catch confirmed, playing sound");
		executorService.execute(this::playCatchSound);
	}

	private void playCatchSound()
	{
		float gain = volumeToGain(config.volume());

		try
		{
			if (CUSTOM_SOUND.isFile())
			{
				log.debug("Playing Master Farmer catch sound from custom file: {}", CUSTOM_SOUND);
				audioPlayer.play(CUSTOM_SOUND, gain);
			}
			else if (BUNDLED_SOUND.isFile())
			{
				log.debug("Playing Master Farmer catch sound from bundled cache: {}", BUNDLED_SOUND);
				audioPlayer.play(BUNDLED_SOUND, gain);
			}
			else
			{
				log.debug("Playing Master Farmer catch sound from classpath resource: {}", FALLBACK_SOUND);
				audioPlayer.play(MePocketsPlugin.class, FALLBACK_SOUND, gain);
			}
		}
		catch (LineUnavailableException | UnsupportedAudioFileException | RuntimeException ex)
		{
			log.debug("Unable to play Master Farmer catch sound", ex);
		}
		catch (Exception ex)
		{
			log.debug("Unable to load Master Farmer catch sound", ex);
		}
	}

	private void cacheBundledSound()
	{
		if (BUNDLED_SOUND.isFile())
		{
			return;
		}

		try
		{
			Files.createDirectories(SOUND_DIR.toPath());
			try (InputStream inputStream = MePocketsPlugin.class.getResourceAsStream(FALLBACK_SOUND))
			{
				if (inputStream == null)
				{
					log.debug("Bundled Master Farmer sound resource not found: {}", FALLBACK_SOUND);
					return;
				}

				Files.copy(inputStream, BUNDLED_SOUND.toPath(), StandardCopyOption.REPLACE_EXISTING);
				log.debug("Cached bundled Master Farmer sound to {}", BUNDLED_SOUND);
			}
		}
		catch (IOException ex)
		{
			log.debug("Unable to cache bundled Master Farmer sound", ex);
		}
	}

	private static String normalizeMessage(String message)
	{
		return Text.standardize(message)
			.replaceAll("[^a-z0-9]+", " ")
			.trim();
	}

	private static boolean isMasterFarmer(NPC npc)
	{
		switch (npc.getId())
		{
			case NpcID.MASTER_FARMER_1:
			case NpcID.MASTER_FARMER_2:
			case NpcID.MASTER_FARMER_1_F:
			case NpcID.MASTER_FARMER_2_F:
			case NpcID.VARLAMORE_MASTER_FARMER_M_1:
			case NpcID.VARLAMORE_MASTER_FARMER_M_2:
			case NpcID.VARLAMORE_MASTER_FARMER_M_3:
			case NpcID.VARLAMORE_MASTER_FARMER_M_4:
			case NpcID.VARLAMORE_MASTER_FARMER_F_1:
			case NpcID.VARLAMORE_MASTER_FARMER_F_2:
			case NpcID.VARLAMORE_MASTER_FARMER_F_3:
			case NpcID.VARLAMORE_MASTER_FARMER_F_4:
			case NpcID.KASTORI_MASTER_FARMER_M_1:
			case NpcID.KASTORI_MASTER_FARMER_M_2:
			case NpcID.KASTORI_MASTER_FARMER_F_1:
			case NpcID.KASTORI_MASTER_FARMER_F_2:
				return true;
			default:
				return false;
		}
	}

	private static float volumeToGain(int volume)
	{
		if (volume <= 0)
		{
			return -80.0f;
		}

		double clampedVolume = Math.min(volume, 100) / 100.0;
		return (float) (20.0 * Math.log10(clampedVolume));
	}

	@Provides
	MePocketsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(MePocketsConfig.class);
	}
}
