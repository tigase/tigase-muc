/*
 * Tigase MUC - Multi User Chat component for Tigase
 * Copyright (C) 2007 Tigase, Inc. (office@tigase.com)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. Look for COPYING file in the top folder.
 * If not, see http://www.gnu.org/licenses/.
 */
package tigase.muc;

import org.junit.Test;
import tigase.component.exceptions.RepositoryException;
import tigase.eventbus.EventBusFactory;
import tigase.kernel.core.Kernel;
import tigase.muc.modules.MAMQueryModule;
import tigase.muc.modules.MAMQueryParser;
import tigase.muc.modules.PresenceModuleImpl;
import tigase.server.Packet;
import tigase.util.stringprep.TigaseStringprepException;
import tigase.vhosts.DummyVHostManager;
import tigase.xml.Element;
import tigase.xmpp.jid.BareJID;
import tigase.xmpp.jid.JID;

import java.util.List;
import java.util.Objects;

import static org.junit.Assert.*;
import static tigase.muc.RoomConfig.MUC_ROOMCONFIG_PUBLICROOM_KEY;

/**
 * Verifies that an occupant cannot add elements to its stanzas that only the room may add, which would allow it to claim
 * the real JID, affiliation or role of someone else, or a stanza ID assigned by the room.
 */
public class RoomOnlyElementsTest
		extends AbstractMucTest {

	private static final String MUC_USER_XMLNS = "http://jabber.org/protocol/muc#user";

	private final String vhost = "tigase.org";
	private final String componentName = "muc";
	private final JID adminJID = JID.jidInstanceNS("admin", vhost, "resource");
	private final String adminNick = "thirdwitch";
	private final JID userJID = JID.jidInstanceNS("user", vhost, "resource");
	private final String userNick = "secondwitch";
	private final BareJID roomJID = BareJID.bareJIDInstanceNS("room", componentName + "." + vhost);

	protected void registerBeans(Kernel kernel) {
		super.registerBeans(kernel);
		getMucKernel().registerBean(PresenceModuleImpl.class).exec();
		try {
			getMucKernel().registerBean("eventBus").asInstance(EventBusFactory.getInstance()).exportable().exec();
			getMucKernel().registerBean("mucRepository").asInstance(new MockMucRepository()).exportable().exec();
			getMucKernel().registerBean(MAMQueryParser.class).exec();
			getMucKernel().registerBean(MAMQueryModule.class).exec();
		} catch (RepositoryException e) {
			throw new RuntimeException(e);
		}
		final DummyVHostManager vHostManager = getKernel().getInstance(DummyVHostManager.class);
		vHostManager.addVhost(vhost);
	}

	@Test
	public void testMucUserElementIsRemoved() throws RepositoryException, TigaseStringprepException {
		MUCComponent component = this.getInstance(MUCComponent.class);
		joinRoom(component, new Element("presence"));
		writer.clear();

		// the user claims to be the admin in a groupchat message
		component.processPacket(Packet.packetInstance(new Element("message").withAttribute("type", "groupchat")
															  .withElement("body", body -> body.setCData("Good morrow"))
															  .withElement("x", MUC_USER_XMLNS, x -> x.withElement(
																	  "item", item -> item.withAttribute("jid",
																										 adminJID.getBareJID()
																												 .toString())
																			  .withAttribute("affiliation", "owner"))),
													  userJID, JID.jidInstance(roomJID)));

		Element messageToAdmin = findByNameAndTo("message", adminJID);
		assertEquals("Good morrow", messageToAdmin.getChildCData(el -> "body".equals(el.getName())));
		assertNull(messageToAdmin.getChild("x", MUC_USER_XMLNS));
		writer.clear();

		component.processPacket(Packet.packetInstance(new Element("iq").withAttribute("type", "set")
															  .withElement("query", "urn:xmpp:mam:1",
																		   query -> query.setAttribute("queryid", "q1")),
													  adminJID, JID.jidInstance(roomJID)));

		List<Element> archived = writer.getElements()
				.stream()
				.filter(it -> "message".equals(it.getName()) && adminJID.toString().equals(it.getAttribute("to")))
				.map(it -> it.findChild(el -> "result".equals(el.getName())))
				.filter(Objects::nonNull)
				.map(it -> it.findChild(el -> "forwarded".equals(el.getName())))
				.filter(Objects::nonNull)
				.map(it -> it.findChild(el -> "message".equals(el.getName())))
				.filter(Objects::nonNull)
				.toList();
		assertEquals(1, archived.size());
		assertNull(archived.get(0).getChild("x", MUC_USER_XMLNS));
		writer.clear();

		// the same in a private message
		component.processPacket(Packet.packetInstance(new Element("message").withAttribute("type", "chat")
															  .withElement("body", body -> body.setCData("Good morrow"))
															  .withElement("x", MUC_USER_XMLNS, x -> x.withElement(
																	  "item", item -> item.withAttribute("jid",
																										 adminJID.getBareJID()
																												 .toString()))),
													  userJID, JID.jidInstance(roomJID, adminNick)));

		Element privateMessage = findByNameAndTo("message", adminJID);
		assertEquals("Good morrow", privateMessage.getChildCData(el -> "body".equals(el.getName())));
		Element privateMucUser = privateMessage.getChild("x", MUC_USER_XMLNS);
		assertNotNull(privateMucUser);
		assertTrue(privateMucUser.getChildren() == null || privateMucUser.getChildren().isEmpty());
	}

	@Test
	public void testPresenceElementsOfRoomAreRemoved() throws RepositoryException, TigaseStringprepException {
		MUCComponent component = this.getInstance(MUCComponent.class);

		// the user claims to be the admin and to wear a hat when joining
		joinRoom(component, new Element("presence").withElement("x", MUC_USER_XMLNS, x -> x.withElement("item",
																										 item -> item.withAttribute(
																												 "jid",
																												 adminJID.toString())
																												 .withAttribute(
																														 "affiliation",
																														 "owner")
																												 .withAttribute(
																														 "role",
																														 "moderator")))
				.withElement("hats", "urn:xmpp:hats:0", hats -> hats.withElement("hat", hat -> hat.withAttribute("uri",
																												 "http://example.org/hats/admin")
						.withAttribute("title", "Admin"))));

		Element userPresence = writer.getElements()
				.stream()
				.filter(el -> "presence".equals(el.getName()))
				.filter(el -> adminJID.toString().equals(el.getAttribute("to")))
				.filter(el -> el.getAttribute("from").endsWith("/" + userNick))
				.findFirst()
				.orElseThrow();
		List<Element> mucUserElements = userPresence.findChildren(
				el -> "x".equals(el.getName()) && MUC_USER_XMLNS.equals(el.getXMLNS()));
		assertEquals(1, mucUserElements.size());
		List<Element> items = mucUserElements.get(0).findChildren(el -> "item".equals(el.getName()));
		assertEquals(1, items.size());
		assertEquals("none", items.get(0).getAttribute("affiliation"));
		assertNotEquals(adminJID.toString(), items.get(0).getAttribute("jid"));
		assertNull(userPresence.getChild("hats", "urn:xmpp:hats:0"));
	}

	@Test
	public void testStanzaIdOfRoomIsRemoved() throws RepositoryException, TigaseStringprepException {
		MUCComponent component = this.getInstance(MUCComponent.class);
		joinRoom(component, new Element("presence"));
		writer.clear();

		// the user claims stanza IDs assigned by the room, in different spellings of its address
		component.processPacket(Packet.packetInstance(new Element("message").withAttribute("type", "groupchat")
															  .withElement("body", body -> body.setCData("Good morrow"))
															  .withElement("stanza-id", "urn:xmpp:sid:0",
																		   sid -> sid.withAttribute("id", "forged-1")
																				   .withAttribute("by",
																								  roomJID.toString()))
															  .withElement("stanza-id", "urn:xmpp:sid:0",
																		   sid -> sid.withAttribute("id", "forged-2")
																				   .withAttribute("by",
																								  "Room@MUC.Tigase.org")),
													  userJID, JID.jidInstance(roomJID)));

		Element messageToAdmin = findByNameAndTo("message", adminJID);
		assertEquals(List.of(), forgedStanzaIds(messageToAdmin));
		writer.clear();

		component.processPacket(Packet.packetInstance(new Element("iq").withAttribute("type", "set")
															  .withElement("query", "urn:xmpp:mam:1",
																		   query -> query.setAttribute("queryid", "q1")),
													  adminJID, JID.jidInstance(roomJID)));
		Element archived = writer.getElements()
				.stream()
				.filter(it -> "message".equals(it.getName()) && adminJID.toString().equals(it.getAttribute("to")))
				.map(it -> it.findChild(el -> "result".equals(el.getName())))
				.filter(Objects::nonNull)
				.map(it -> it.findChild(el -> "forwarded".equals(el.getName())))
				.filter(Objects::nonNull)
				.map(it -> it.findChild(el -> "message".equals(el.getName())))
				.filter(Objects::nonNull)
				.findFirst()
				.orElseThrow();
		assertEquals(List.of(), forgedStanzaIds(archived));
	}

	@Test
	public void testDelaysAndStanzaIdsOfRoomAreRemoved() throws RepositoryException, TigaseStringprepException {
		MUCComponent component = this.getInstance(MUCComponent.class);
		joinRoom(component, new Element("presence"));

		for (JID to : List.of(JID.jidInstance(roomJID), JID.jidInstance(roomJID, adminNick))) {
			writer.clear();
			Element message = new Element("message").withAttribute("type", to.getResource() == null ? "groupchat" : "chat")
					.withElement("body", body -> body.setCData("Good morrow"));
			for (String room : List.of(roomJID.toString(), "Room@MUC.Tigase.org")) {
				message.withElement("delay", "urn:xmpp:delay",
									delay -> delay.withAttribute("from", room).withAttribute("stamp", "2001-09-09T01:46:40Z"));
				message.withElement("x", "jabber:x:delay",
									delay -> delay.withAttribute("from", room).withAttribute("stamp", "20010909T01:46:40"));
				message.withElement("stanza-id", "urn:xmpp:sid:0",
									sid -> sid.withAttribute("by", room).withAttribute("id", "forged"));
			}
			component.processPacket(Packet.packetInstance(message, userJID, to));

			Element received = findByNameAndTo("message", adminJID);
			assertEquals("Good morrow", received.getChildCData(el -> "body".equals(el.getName())));
			assertNull(received.getChild("delay", "urn:xmpp:delay"));
			assertNull(received.getChild("x", "jabber:x:delay"));
			assertNull(received.findChild(el -> "forged".equals(el.getAttribute("id"))));
		}
	}

	/**
	 * Returns the IDs of the stanza IDs of the room in the message that are not the single one assigned by the room.
	 */
	private List<String> forgedStanzaIds(Element message) {
		List<Element> stanzaIds = message.findChildren(
				el -> "stanza-id".equals(el.getName()) && "urn:xmpp:sid:0".equals(el.getXMLNS()));
		assertNotNull(stanzaIds);
		assertEquals(1, stanzaIds.size());
		return stanzaIds.stream()
				.map(el -> el.getAttribute("id"))
				.filter(id -> id.startsWith("forged"))
				.toList();
	}

	/**
	 * The admin creates the room, then the user joins it with the given presence.
	 */
	private void joinRoom(MUCComponent component, Element userPresence) throws RepositoryException, TigaseStringprepException {
		component.processPacket(Packet.packetInstance(
				new Element("presence").withElement("x", "http://jabber.org/protocol/muc", (String) null), adminJID,
				JID.jidInstance(roomJID, adminNick)));
		Room room = getMucKernel().getInstance(MockMucRepository.class).getRoom(roomJID);
		room.getConfig().setValue(MUC_ROOMCONFIG_PUBLICROOM_KEY, "true");
		room.setRoomLocked(false);
		writer.clear();
		component.processPacket(Packet.packetInstance(
				userPresence.withElement("x", "http://jabber.org/protocol/muc", (String) null), userJID,
				JID.jidInstance(roomJID, userNick)));
	}

	private Element findByNameAndTo(String name, JID toJid) {
		return writer.getElements()
				.stream()
				.filter(el -> el.getName().equals(name))
				.filter(el -> toJid.toString().equals(el.getAttribute("to")))
				.findFirst()
				.orElseThrow();
	}
}
